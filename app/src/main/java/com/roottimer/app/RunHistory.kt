package com.roottimer.app

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicLong

enum class RunSource {
    MANUAL,
    AUTO;

    companion object {
        fun fromName(name: String?): RunSource =
            entries.firstOrNull { it.name == name } ?: MANUAL
    }
}

enum class RunStatus {
    RUNNING,
    SUCCESS,
    UNVERIFIED,
    FAILED,
    ERROR,
    INTERRUPTED;

    companion object {
        fun fromName(name: String?): RunStatus =
            entries.firstOrNull { it.name == name } ?: ERROR
    }
}

data class RunRecord(
    val id: Long,
    val startedAtMs: Long,
    val finishedAtMs: Long? = null,
    val durationMs: Long? = null,
    val source: RunSource,
    val status: RunStatus,
    val exitCode: Int? = null,
    val ksuLoaded: Boolean = false,
    val safeMode: Boolean = false,
    val note: String? = null,
    val logs: List<String> = emptyList(),
)

/**
 * Thread-safe persistent store for exploit run history.
 *
 * Stored separately from Prefs.NAME (roottimer_prefs.xml) because the native
 * exploit payload parses roottimer_prefs.xml directly.
 */
object RunHistoryStore {
    private const val FILE_NAME = "run_history.json"
    private const val MAX_ENTRIES = 50
    private const val MAX_LOG_LINES = 60
    private const val HEAD_LOG_LINES = 15

    private val lock = Any()
    private val lastId = AtomicLong(0L)
    private val activeStarts = mutableMapOf<Long, Long>()
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        for (listener in listeners) {
            runCatching { listener() }
        }
    }

    private fun nextRunId(nowMs: Long): Long {
        while (true) {
            val prev = lastId.get()
            val candidate = maxOf(nowMs, prev + 1L)
            if (lastId.compareAndSet(prev, candidate)) return candidate
        }
    }

    fun startRun(context: Context, source: RunSource, safeMode: Boolean): Long {
        val now = System.currentTimeMillis()
        val id = nextRunId(now)
        synchronized(lock) {
            activeStarts[id] = SystemClock.elapsedRealtime()
            val current = loadNormalizedLocked(context)
            val entry = RunRecord(
                id = id,
                startedAtMs = now,
                source = source,
                status = RunStatus.RUNNING,
                safeMode = safeMode,
            )
            val updated = (listOf(entry) + current).take(MAX_ENTRIES)
            saveLocked(context, updated)
        }
        notifyListeners()
        return id
    }

    fun finishRun(
        context: Context,
        runId: Long,
        status: RunStatus,
        exitCode: Int?,
        ksuLoaded: Boolean,
        note: String? = null,
        logs: List<String> = emptyList(),
    ) {
        val finishedAt = System.currentTimeMillis()
        synchronized(lock) {
            val startElapsed = activeStarts.remove(runId)
            val durationMs = startElapsed?.let { maxOf(0L, SystemClock.elapsedRealtime() - it) }
            val current = loadNormalizedLocked(context).toMutableList()
            val idx = current.indexOfFirst { it.id == runId }
            if (idx >= 0) {
                val existing = current[idx]
                current[idx] = existing.copy(
                    finishedAtMs = finishedAt,
                    durationMs = durationMs ?: maxOf(0L, finishedAt - existing.startedAtMs),
                    status = status,
                    exitCode = exitCode,
                    ksuLoaded = ksuLoaded,
                    note = note?.takeIf { it.isNotBlank() },
                    logs = compactLogs(logs),
                )
                saveLocked(context, current)
            }
        }
        notifyListeners()
    }

    fun recordCompleted(
        context: Context,
        source: RunSource,
        status: RunStatus,
        safeMode: Boolean,
        exitCode: Int? = null,
        ksuLoaded: Boolean = false,
        note: String? = null,
        logs: List<String> = emptyList(),
    ) {
        val now = System.currentTimeMillis()
        val id = nextRunId(now)
        synchronized(lock) {
            val current = loadNormalizedLocked(context)
            val entry = RunRecord(
                id = id,
                startedAtMs = now,
                finishedAtMs = now,
                durationMs = 0L,
                source = source,
                status = status,
                exitCode = exitCode,
                ksuLoaded = ksuLoaded,
                safeMode = safeMode,
                note = note?.takeIf { it.isNotBlank() },
                logs = compactLogs(logs),
            )
            val updated = (listOf(entry) + current).take(MAX_ENTRIES)
            saveLocked(context, updated)
        }
        notifyListeners()
    }

    fun load(context: Context): List<RunRecord> = synchronized(lock) {
        loadNormalizedLocked(context)
    }

    fun clear(context: Context) {
        synchronized(lock) {
            val remaining = loadNormalizedLocked(context).filter { it.id in activeStarts }
            saveLocked(context, remaining)
        }
        notifyListeners()
    }

    private fun compactLogs(logs: List<String>): List<String> {
        if (logs.size <= MAX_LOG_LINES) return logs.toList()
        val tailCount = MAX_LOG_LINES - HEAD_LOG_LINES
        val omitted = logs.size - MAX_LOG_LINES
        return buildList(MAX_LOG_LINES + 1) {
            addAll(logs.take(HEAD_LOG_LINES))
            add("... ($omitted lines omitted) ...")
            addAll(logs.takeLast(tailCount))
        }
    }

    private fun historyFile(context: Context): File =
        File(context.applicationContext.filesDir, FILE_NAME)

    private fun loadNormalizedLocked(context: Context): List<RunRecord> {
        val file = historyFile(context)
        if (!file.isFile) return emptyList()
        val parsed = runCatching {
            val arr = JSONArray(file.readText())
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(fromJson(obj))
                }
            }
        }.getOrElse { emptyList() }

        var changed = false
        val normalized = parsed.map { record ->
            if (record.status == RunStatus.RUNNING && record.id !in activeStarts) {
                changed = true
                record.copy(status = RunStatus.INTERRUPTED)
            } else {
                record
            }
        }
        if (changed) {
            saveLocked(context, normalized)
        }
        return normalized
    }

    private fun saveLocked(context: Context, entries: List<RunRecord>) {
        val arr = JSONArray()
        for (entry in entries) {
            arr.put(toJson(entry))
        }
        val file = historyFile(context)
        val tmp = File(file.parentFile, "$FILE_NAME.tmp")
        runCatching {
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(file)) {
                file.writeText(arr.toString())
                tmp.delete()
            }
        }
    }

    private fun toJson(record: RunRecord): JSONObject = JSONObject().apply {
        put("id", record.id)
        put("startedAtMs", record.startedAtMs)
        record.finishedAtMs?.let { put("finishedAtMs", it) }
        record.durationMs?.let { put("durationMs", it) }
        put("source", record.source.name)
        put("status", record.status.name)
        record.exitCode?.let { put("exitCode", it) }
        put("ksuLoaded", record.ksuLoaded)
        put("safeMode", record.safeMode)
        record.note?.let { put("note", it) }
        if (record.logs.isNotEmpty()) {
            val arr = JSONArray()
            for (line in record.logs) arr.put(line)
            put("logs", arr)
        }
    }

    private fun fromJson(obj: JSONObject): RunRecord {
        val logsArr = obj.optJSONArray("logs")
        val logs = if (logsArr != null) {
            buildList(logsArr.length()) {
                for (i in 0 until logsArr.length()) {
                    if (!logsArr.isNull(i)) add(logsArr.optString(i))
                }
            }
        } else {
            emptyList()
        }
        return RunRecord(
            id = obj.optLong("id"),
            startedAtMs = obj.optLong("startedAtMs"),
            finishedAtMs = if (obj.has("finishedAtMs") && !obj.isNull("finishedAtMs")) obj.optLong("finishedAtMs") else null,
            durationMs = if (obj.has("durationMs") && !obj.isNull("durationMs")) obj.optLong("durationMs") else null,
            source = RunSource.fromName(if (obj.has("source") && !obj.isNull("source")) obj.optString("source") else null),
            status = RunStatus.fromName(if (obj.has("status") && !obj.isNull("status")) obj.optString("status") else null),
            exitCode = if (obj.has("exitCode") && !obj.isNull("exitCode")) obj.optInt("exitCode") else null,
            ksuLoaded = obj.optBoolean("ksuLoaded", false),
            safeMode = obj.optBoolean("safeMode", false),
            note = if (obj.has("note") && !obj.isNull("note")) obj.optString("note") else null,
            logs = logs,
        )
    }
}

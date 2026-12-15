package com.roottimer.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.roottimer.app.R
import com.roottimer.app.RunRecord
import com.roottimer.app.RunSource
import com.roottimer.app.RunStatus
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private data class StatusPresentation(
    val labelRes: Int,
    val color: Color,
    val icon: ImageVector,
)

private fun statusPresentation(status: RunStatus): StatusPresentation = when (status) {
    RunStatus.RUNNING -> StatusPresentation(
        R.string.history_status_running,
        Warn,
        Icons.Filled.Schedule,
    )
    RunStatus.SUCCESS -> StatusPresentation(
        R.string.history_status_success,
        Accent,
        Icons.Filled.CheckCircle,
    )
    RunStatus.UNVERIFIED -> StatusPresentation(
        R.string.history_status_unverified,
        Warn,
        Icons.Filled.Warning,
    )
    RunStatus.INTERRUPTED -> StatusPresentation(
        R.string.history_status_interrupted,
        Warn,
        Icons.Filled.Warning,
    )
    RunStatus.FAILED -> StatusPresentation(
        R.string.history_status_failed,
        Danger,
        Icons.Filled.Error,
    )
    RunStatus.ERROR -> StatusPresentation(
        R.string.history_status_error,
        Danger,
        Icons.Filled.Error,
    )
}

private fun formatDuration(durationMs: Long): String {
    if (durationMs < 1_000L) return "<1s"
    val totalSeconds = durationMs / 1_000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return if (minutes > 0) "${minutes}m ${seconds}s" else "${seconds}s"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RunHistorySheet(
    records: List<RunRecord>,
    onDismiss: () -> Unit,
    onClear: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var expandedId by remember { mutableStateOf<Long?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val dateFormatter = remember {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault())
    }
    val successCount = remember(records) { records.count { it.status == RunStatus.SUCCESS } }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Surface1,
        contentColor = TextPrimary,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 240.dp, max = 560.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.History,
                    contentDescription = null,
                    tint = Accent,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.history_title),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                    )
                    if (records.isNotEmpty()) {
                        Text(
                            stringResource(
                                R.string.history_summary_fmt,
                                records.size,
                                successCount,
                            ),
                            fontSize = 12.sp,
                            color = TextSecondary,
                        )
                    }
                }
                if (records.isNotEmpty()) {
                    IconButton(onClick = { showClearConfirm = true }) {
                        Icon(
                            Icons.Filled.DeleteOutline,
                            contentDescription = stringResource(R.string.history_clear),
                            tint = TextSecondary,
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = Surface2)

            if (records.isEmpty()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Filled.History,
                            contentDescription = null,
                            tint = TextSecondary,
                            modifier = Modifier.size(38.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            stringResource(R.string.history_empty),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.history_empty_desc),
                            fontSize = 12.sp,
                            color = TextSecondary,
                        )
                    }
                }
            } else {
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(records, key = { it.id }) { record ->
                        RunHistoryCard(
                            record = record,
                            formattedTime = dateFormatter.format(Date(record.startedAtMs)),
                            expanded = expandedId == record.id,
                            onToggleExpand = {
                                expandedId = if (expandedId == record.id) null else record.id
                            },
                        )
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = {
                Text(
                    stringResource(R.string.history_clear_title),
                    fontWeight = FontWeight.Bold,
                )
            },
            text = { Text(stringResource(R.string.history_clear_msg)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        expandedId = null
                        onClear()
                    }
                ) {
                    Text(
                        stringResource(R.string.history_clear_confirm),
                        color = Danger,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
        )
    }
}

@Composable
private fun RunHistoryCard(
    record: RunRecord,
    formattedTime: String,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    val presentation = statusPresentation(record.status)
    val hasDetails = record.logs.isNotEmpty() || !record.note.isNullOrBlank()

    Card(
        onClick = onToggleExpand,
        colors = CardDefaults.cardColors(containerColor = Surface2),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    presentation.icon,
                    contentDescription = null,
                    tint = presentation.color,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(presentation.labelRes),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = presentation.color,
                )
                Spacer(Modifier.width(8.dp))
                HistoryTag(
                    text = stringResource(
                        if (record.source == RunSource.AUTO) R.string.history_source_auto
                        else R.string.history_source_manual
                    ),
                    color = TextSecondary,
                )
                if (record.safeMode) {
                    Spacer(Modifier.width(6.dp))
                    HistoryTag(
                        text = stringResource(R.string.history_safe_mode),
                        color = Warn,
                    )
                }
                Spacer(Modifier.weight(1f))
                if (hasDetails) {
                    Icon(
                        if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            val metaParts = buildList {
                add(formattedTime)
                record.durationMs?.let { add(formatDuration(it)) }
                record.exitCode?.let { add(stringResource(R.string.history_exit_fmt, it)) }
            }
            Text(
                metaParts.joinToString(" · "),
                fontSize = 11.sp,
                color = TextSecondary,
            )

            if (!record.note.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    record.note,
                    fontSize = 12.sp,
                    color = if (record.status == RunStatus.FAILED || record.status == RunStatus.ERROR) {
                        Danger
                    } else {
                        TextPrimary
                    },
                )
            }

            if (expanded) {
                Spacer(Modifier.height(10.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Term, RoundedCornerShape(10.dp))
                        .padding(10.dp)
                ) {
                    if (record.logs.isEmpty()) {
                        Text(
                            stringResource(R.string.history_no_logs),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = TextSecondary,
                        )
                    } else {
                        for (line in record.logs) {
                            Text(
                                line,
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                fontFamily = FontFamily.Monospace,
                                color = logLineColor(line),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryTag(text: String, color: Color) {
    Surface(
        color = Surface1,
        shape = RoundedCornerShape(50),
    ) {
        Text(
            text,
            Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = color,
        )
    }
}

package dev.pidesk.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pidesk.app.R
import dev.pidesk.app.model.ProcessInfo
import dev.pidesk.app.ui.components.PiCard
import dev.pidesk.app.ui.components.PiSearchBar
import dev.pidesk.app.ui.components.PillBadge
import dev.pidesk.app.ui.components.formatBytesShort
import dev.pidesk.app.ui.theme.PiDeskThemeDefaults
import java.util.Locale

private enum class ProcessSort { CPU, RAM, PID }

@Composable
fun ProcessesScreen(
    processes: List<ProcessInfo>,
    onKill: (pid: Int, force: Boolean) -> Unit,
    bottomContentPadding: Dp = 16.dp
) {
    val semantic = PiDeskThemeDefaults.semantic
    var query by remember { mutableStateOf("") }
    var sortBy by remember { mutableStateOf(ProcessSort.CPU) }
    var target by remember { mutableStateOf<ProcessInfo?>(null) }

    val filtered = remember(processes, query, sortBy) {
        val base = if (query.isBlank()) processes else processes.filter {
            it.name.contains(query, ignoreCase = true) ||
                it.command.contains(query, ignoreCase = true) ||
                it.user.contains(query, ignoreCase = true) ||
                it.pid.toString().contains(query)
        }
        when (sortBy) {
            ProcessSort.CPU -> base.sortedByDescending { it.cpuPercent }
            ProcessSort.RAM -> base.sortedByDescending { it.memoryBytes }
            ProcessSort.PID -> base.sortedBy { it.pid }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PiSearchBar(
            query = query,
            onQueryChange = { query = it },
            placeholder = stringResource(R.string.search_processes),
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val sortOptions = listOf(
                ProcessSort.CPU to R.string.sort_cpu,
                ProcessSort.RAM to R.string.sort_ram,
                ProcessSort.PID to R.string.sort_pid
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
                sortOptions.forEachIndexed { index, (option, labelRes) ->
                    SegmentedButton(
                        selected = sortBy == option,
                        onClick = { sortBy = option },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = sortOptions.size),
                        label = { Text(stringResource(labelRes), maxLines = 1) }
                    )
                }
            }
            PillBadge(text = "${filtered.size}", color = MaterialTheme.colorScheme.primary)
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = bottomContentPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(filtered, key = { it.pid }) { proc ->
                PiCard(contentPadding = 14.dp, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = proc.name,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                PillBadge(text = "PID ${proc.pid}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(
                                text = proc.command,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PillBadge(
                                    text = String.format(Locale.US, "CPU %.1f%%", proc.cpuPercent),
                                    color = if (proc.cpuPercent >= 50f) semantic.warn else MaterialTheme.colorScheme.primary
                                )
                                PillBadge(
                                    text = formatBytesShort(proc.memoryBytes),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                PillBadge(
                                    text = proc.user,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        FilledTonalButton(
                            onClick = { target = proc },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            )
                        ) {
                            Text(stringResource(R.string.action_kill))
                        }
                    }
                }
            }
        }
    }

    target?.let { proc ->
        AlertDialog(
            onDismissRequest = { target = null },
            title = { Text("${stringResource(R.string.action_kill)}: ${proc.name}") },
            text = {
                Text(
                    "PID ${proc.pid} (${proc.user})\n${proc.command}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onKill(proc.pid, false)
                    target = null
                }) { Text("SIGTERM") }
            },
            dismissButton = {
                TextButton(onClick = {
                    onKill(proc.pid, true)
                    target = null
                }) { Text("SIGKILL", color = MaterialTheme.colorScheme.error) }
            }
        )
    }
}

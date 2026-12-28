package dev.pidesk.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import dev.pidesk.app.R
import dev.pidesk.app.model.ProcessInfo

@Composable
fun ProcessesScreen(
    processes: List<ProcessInfo>,
    onKill: (pid: Int, force: Boolean) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<ProcessInfo?>(null) }

    val filtered = remember(processes, query) {
        if (query.isBlank()) processes
        else processes.filter {
            it.name.contains(query, ignoreCase = true) ||
                it.command.contains(query, ignoreCase = true) ||
                it.user.contains(query, ignoreCase = true)
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(stringResource(R.string.search_processes)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filtered, key = { it.pid }) { proc ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(12.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("${proc.name} (PID ${proc.pid})", fontWeight = FontWeight.SemiBold)
                            Text(proc.command, style = MaterialTheme.typography.bodySmall, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                "${proc.user} · ${String.format("%.1f%%", proc.cpuPercent)} CPU · ${proc.memoryBytes / (1024 * 1024)} MB",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        OutlinedButton(onClick = { target = proc }) {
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
            text = { Text("PID ${proc.pid} (${proc.user})") },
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
                }) { Text("SIGKILL") }
            }
        )
    }
}

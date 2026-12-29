package dev.pidesk.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pidesk.app.R
import dev.pidesk.app.model.LogLine
import dev.pidesk.app.model.ServiceAction
import dev.pidesk.app.model.SystemdService
import dev.pidesk.app.ui.components.PiCard
import dev.pidesk.app.ui.components.PiSearchBar
import dev.pidesk.app.ui.components.PillBadge
import dev.pidesk.app.ui.components.StatusDot
import dev.pidesk.app.ui.theme.PiDeskThemeDefaults
import dev.pidesk.app.ui.theme.TerminalBg
import dev.pidesk.app.ui.theme.TerminalError
import dev.pidesk.app.ui.theme.TerminalHeaderBg
import dev.pidesk.app.ui.theme.TerminalText
import dev.pidesk.app.ui.theme.TerminalTimestamp
import dev.pidesk.app.ui.theme.tabularMono

private enum class ServiceFilterKind { ALL, ACTIVE, FAILED, INACTIVE }

@Composable
fun ServicesScreen(
    services: List<SystemdService>,
    selectedUnit: String?,
    logs: List<LogLine>,
    onRefresh: () -> Unit,
    onAction: (unit: String, action: ServiceAction) -> Unit,
    onSelectLogs: (unit: String?) -> Unit,
    bottomContentPadding: Dp = 16.dp
) {
    val semantic = PiDeskThemeDefaults.semantic

    AnimatedContent(
        targetState = selectedUnit,
        transitionSpec = {
            fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(120))
        },
        label = "services_nav"
    ) { activeUnit ->
        if (activeUnit != null) {
            BackHandler { onSelectLogs(null) }
            val activeSvc = services.firstOrNull { it.unit == activeUnit }
            ServiceLogsView(
                unit = activeUnit,
                service = activeSvc,
                logs = logs,
                onBack = { onSelectLogs(null) },
                onRefresh = { onSelectLogs(activeUnit) },
                onAction = { action -> onAction(activeUnit, action) }
            )
        } else {
            var query by remember { mutableStateOf("") }
            var filter by remember { mutableStateOf(ServiceFilterKind.ALL) }

            val filtered = remember(services, query, filter) {
                val q = query.trim()
                services.filter { svc ->
                    val matchesFilter = when (filter) {
                        ServiceFilterKind.ALL -> true
                        ServiceFilterKind.ACTIVE -> svc.activeState == "active"
                        ServiceFilterKind.FAILED -> svc.activeState == "failed"
                        ServiceFilterKind.INACTIVE -> svc.activeState != "active" && svc.activeState != "failed"
                    }
                    matchesFilter && (q.isEmpty() || svc.unit.contains(q, ignoreCase = true) || svc.description.contains(q, ignoreCase = true))
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
                    .padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PiSearchBar(
                        query = query,
                        onQueryChange = { query = it },
                        placeholder = stringResource(R.string.services_search),
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalIconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = filter == ServiceFilterKind.ALL,
                            onClick = { filter = ServiceFilterKind.ALL },
                            label = { Text(stringResource(R.string.services_all)) }
                        )
                        FilterChip(
                            selected = filter == ServiceFilterKind.ACTIVE,
                            onClick = { filter = ServiceFilterKind.ACTIVE },
                            label = { Text(stringResource(R.string.services_active)) }
                        )
                        FilterChip(
                            selected = filter == ServiceFilterKind.FAILED,
                            onClick = { filter = ServiceFilterKind.FAILED },
                            label = { Text(stringResource(R.string.services_failed)) }
                        )
                        FilterChip(
                            selected = filter == ServiceFilterKind.INACTIVE,
                            onClick = { filter = ServiceFilterKind.INACTIVE },
                            label = { Text(stringResource(R.string.services_inactive)) }
                        )
                    }
                    PillBadge(text = "${filtered.size}", color = MaterialTheme.colorScheme.primary)
                }

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = bottomContentPadding),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filtered, key = { it.unit }) { svc ->
                        val stateColor = when (svc.activeState) {
                            "active" -> semantic.ok
                            "failed" -> semantic.critical
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        PiCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                StatusDot(color = stateColor, size = 8.dp)
                                Text(
                                    text = svc.unit,
                                    style = MaterialTheme.typography.titleSmall.tabularMono().copy(fontWeight = FontWeight.Bold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                PillBadge(text = "${svc.activeState} (${svc.subState})", color = stateColor)
                            }
                            if (svc.description.isNotBlank()) {
                                Text(
                                    text = svc.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (svc.activeState == "active") {
                                    OutlinedButton(onClick = { onAction(svc.unit, ServiceAction.RESTART) }) {
                                        Text(stringResource(R.string.action_restart))
                                    }
                                    FilledTonalButton(
                                        onClick = { onAction(svc.unit, ServiceAction.STOP) },
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = MaterialTheme.colorScheme.errorContainer,
                                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    ) {
                                        Text(stringResource(R.string.action_stop))
                                    }
                                } else {
                                    FilledTonalButton(onClick = { onAction(svc.unit, ServiceAction.START) }) {
                                        Text(stringResource(R.string.action_start))
                                    }
                                }
                                Spacer(modifier = Modifier.weight(1f))
                                Button(onClick = { onSelectLogs(svc.unit) }) {
                                    Text(stringResource(R.string.action_logs))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServiceLogsView(
    unit: String,
    service: SystemdService?,
    logs: List<LogLine>,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onAction: (ServiceAction) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = unit,
                        style = MaterialTheme.typography.titleSmall.tabularMono().copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    service?.let {
                        Text(
                            text = "${it.activeState} (${it.subState})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                OutlinedButton(onClick = { onAction(ServiceAction.RESTART) }) {
                    Text(stringResource(R.string.action_restart))
                }
                FilledTonalIconButton(onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                }
            }
        }

        Surface(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(14.dp),
            shape = RoundedCornerShape(16.dp),
            color = TerminalBg,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f))
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(TerminalHeaderBg)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "journalctl -u $unit",
                        color = TerminalText,
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = "${logs.size} ${stringResource(R.string.docker_lines)}",
                        color = TerminalTimestamp,
                        style = MaterialTheme.typography.labelSmall.tabularMono()
                    )
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                if (logs.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.docker_no_logs), color = TerminalTimestamp)
                    }
                } else {
                    SelectionContainer {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(vertical = 6.dp)
                        ) {
                            itemsIndexed(logs) { idx, line ->
                                val stripe = if (idx % 2 == 0) Color.Transparent else Color.White.copy(alpha = 0.025f)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(stripe)
                                        .padding(horizontal = 10.dp, vertical = 3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    line.timestamp?.let { ts ->
                                        Text(
                                            text = ts.take(19),
                                            color = TerminalTimestamp,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.width(126.dp),
                                            maxLines = 1
                                        )
                                    }
                                    Text(
                                        text = line.message,
                                        color = if (line.stream == "stderr") TerminalError else TerminalText,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

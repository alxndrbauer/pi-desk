package dev.pidesk.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.pidesk.app.R
import dev.pidesk.app.data.HostKeyPrompt
import dev.pidesk.app.model.AuthKind
import dev.pidesk.app.model.ConnectionMode
import dev.pidesk.app.model.DiscoveredHost
import dev.pidesk.app.model.HostProfile
import dev.pidesk.app.ui.components.PiCard
import dev.pidesk.app.ui.components.PillBadge
import dev.pidesk.app.ui.components.StatusDot
import dev.pidesk.app.ui.theme.PiDeskThemeDefaults
import java.io.ByteArrayOutputStream

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostsBottomSheet(
    hosts: List<HostProfile>,
    selectedHostId: String?,
    unsavedDiscovered: List<DiscoveredHost>,
    isScanningLan: Boolean,
    needsLocalNetworkPermission: Boolean,
    onSelectHost: (String) -> Unit,
    onRemoveHost: (String) -> Unit,
    onAddDemoHost: () -> Unit,
    onScanLan: () -> Unit,
    onRequestLocalNetPermission: () -> Unit,
    onOpenTransfer: () -> Unit,
    onOpenAddHost: () -> Unit,
    onSelectDiscovered: (DiscoveredHost) -> Unit,
    onDismiss: () -> Unit
) {
    val semantic = PiDeskThemeDefaults.semantic

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.hosts_title),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalIconButton(onClick = onOpenTransfer) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = stringResource(R.string.action_export_import)
                        )
                    }
                    Button(onClick = onOpenAddHost) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(stringResource(R.string.action_add_host))
                    }
                }
            }

            hosts.forEach { host ->
                val isSelected = host.id == selectedHostId
                PiCard(
                    isHighlighted = isSelected,
                    contentPadding = 12.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onSelectHost(host.id)
                            onDismiss()
                        }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            StatusDot(
                                color = if (isSelected) {
                                    semantic.ok
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                },
                                size = 9.dp
                            )
                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(host.name, fontWeight = FontWeight.SemiBold)
                                    if (host.mode == ConnectionMode.DEMO) {
                                        PillBadge(text = "DEMO", color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                                Text(
                                    text = host.hostname,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(onClick = { onRemoveHost(host.id) }) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = stringResource(R.string.action_delete_host),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (hosts.none { it.mode == ConnectionMode.DEMO }) {
                OutlinedButton(
                    onClick = {
                        onAddDemoHost()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.action_try_demo))
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.discovered_lan), style = MaterialTheme.typography.labelLarge)
                TextButton(onClick = onScanLan, enabled = !isScanningLan) {
                    Text(stringResource(if (isScanningLan) R.string.discovery_scanning else R.string.discovery_scan))
                }
            }

            if (needsLocalNetworkPermission) {
                OutlinedButton(
                    onClick = onRequestLocalNetPermission,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.local_network_permission_allow))
                }
            } else if (unsavedDiscovered.isEmpty() && !isScanningLan) {
                Text(
                    text = stringResource(R.string.discovery_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                unsavedDiscovered.forEach { found ->
                    PiCard(
                        contentPadding = 12.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectDiscovered(found) }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(found.name, fontWeight = FontWeight.Medium)
                                Text(
                                    text = listOfNotNull(found.ip, found.hostname).distinct().joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = found.serviceType,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.planned_v2),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp, bottom = 12.dp)
            )
        }
    }
}

@Composable
fun AddHostDialog(
    prefillName: String,
    prefillHostname: String,
    prefillPort: String,
    prefillHostKey: String?,
    discoveredHosts: List<DiscoveredHost>,
    onAddHost: (
        name: String,
        hostname: String,
        port: Int,
        username: String,
        authKind: AuthKind,
        secret: String,
        privateKeyPem: String
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var name by remember(prefillName) { mutableStateOf(prefillName) }
    var hostname by remember(prefillHostname) { mutableStateOf(prefillHostname) }
    var hostnameEdited by remember(prefillHostname, prefillHostKey) { mutableStateOf(false) }
    var portText by remember(prefillPort) { mutableStateOf(prefillPort) }
    var username by remember { mutableStateOf("pi") }
    var usePassword by remember { mutableStateOf(true) }
    var secret by remember { mutableStateOf("") }
    var showSecret by remember { mutableStateOf(false) }
    var privateKeyPem by remember { mutableStateOf("") }
    var keyFileName by remember { mutableStateOf<String?>(null) }
    var keyFileTooLarge by remember { mutableStateOf(false) }

    LaunchedEffect(discoveredHosts, prefillHostKey) {
        val key = prefillHostKey ?: return@LaunchedEffect
        if (!hostnameEdited) {
            val resolvedIp = discoveredHosts
                .firstOrNull { it.hostname.equals(key, ignoreCase = true) }
                ?.ip
            if (!resolvedIp.isNullOrBlank()) {
                hostname = resolvedIp
            }
        }
    }

    val keyPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val maxKeyBytes = 65_536
            var tooLarge = false
            val content = runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(4096)
                    while (true) {
                        val n = stream.read(buf)
                        if (n <= 0) break
                        if (out.size() + n > maxKeyBytes) {
                            tooLarge = true
                            break
                        }
                        out.write(buf, 0, n)
                    }
                    if (tooLarge) null else out.toString(Charsets.UTF_8.name())
                }
            }.getOrNull()
            if (tooLarge) {
                keyFileTooLarge = true
            } else if (!content.isNullOrBlank()) {
                privateKeyPem = content
                keyFileName = uri.lastPathSegment?.substringAfterLast('/') ?: "SSH Key"
                keyFileTooLarge = false
            }
        }
    }

    val canSubmit = hostname.isNotBlank() && (usePassword || privateKeyPem.isNotBlank())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_add_host)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = hostname,
                    onValueChange = {
                        hostname = it
                        hostnameEdited = true
                    },
                    label = { Text("Hostname / IP") },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Uri
                    ),
                    singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it },
                        label = { Text("Port") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(0.35f)
                    )
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Username") },
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Ascii
                        ),
                        singleLine = true,
                        modifier = Modifier.weight(0.65f)
                    )
                }
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = usePassword,
                        onClick = {
                            usePassword = true
                            keyFileTooLarge = false
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        label = { Text("Password") }
                    )
                    SegmentedButton(
                        selected = !usePassword,
                        onClick = { usePassword = false },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        label = { Text("SSH Key") }
                    )
                }
                if (!usePassword) {
                    OutlinedButton(
                        onClick = { keyPickerLauncher.launch(arrayOf("*/*")) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            keyFileName?.let { stringResource(R.string.ssh_key_loaded, it) }
                                ?: stringResource(R.string.action_select_key_file)
                        )
                    }
                    OutlinedTextField(
                        value = privateKeyPem,
                        onValueChange = {
                            privateKeyPem = it
                            keyFileTooLarge = false
                        },
                        label = { Text(stringResource(R.string.ssh_key_placeholder)) },
                        supportingText = if (keyFileTooLarge) {
                            { Text(stringResource(R.string.ssh_key_too_large)) }
                        } else {
                            null
                        },
                        isError = keyFileTooLarge,
                        minLines = 3,
                        maxLines = 5,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )
                    if (privateKeyPem.isBlank() && !keyFileTooLarge) {
                        Text(
                            text = stringResource(R.string.ssh_key_required),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                @Suppress("DEPRECATION")
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text(if (usePassword) "Password" else "Passphrase (optional)") },
                    visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Password
                    ),
                    trailingIcon = {
                        IconButton(onClick = { showSecret = !showSecret }) {
                            Icon(
                                painter = painterResource(
                                    if (showSecret) R.drawable.ic_visibility_off else R.drawable.ic_visibility
                                ),
                                contentDescription = stringResource(
                                    if (showSecret) R.string.action_hide else R.string.action_show
                                )
                            )
                        }
                    },
                    singleLine = true
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSubmit,
                onClick = {
                    if (canSubmit) {
                        val parsedPort = portText.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: 22
                        val auth = if (usePassword) AuthKind.PASSWORD else AuthKind.SSH_KEY
                        onAddHost(
                            name.trim(),
                            hostname.trim(),
                            parsedPort,
                            username.trim(),
                            auth,
                            secret,
                            if (usePassword) "" else privateKeyPem
                        )
                    }
                }
            ) { Text(stringResource(R.string.action_add_host)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
fun TransferHostsDialog(
    onImportUri: (uri: String, passphrase: String) -> Result<Int>,
    onExportUri: (passphrase: String) -> Result<String>,
    onDismiss: () -> Unit
) {
    var passphrase by remember { mutableStateOf("") }
    var showPassphrase by remember { mutableStateOf(false) }
    var uriInput by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Encrypted Host Transfer") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                @Suppress("DEPRECATION")
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("Passphrase (min. 8 chars)") },
                    visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Password
                    ),
                    trailingIcon = {
                        IconButton(onClick = { showPassphrase = !showPassphrase }) {
                            Icon(
                                painter = painterResource(
                                    if (showPassphrase) R.drawable.ic_visibility_off else R.drawable.ic_visibility
                                ),
                                contentDescription = stringResource(
                                    if (showPassphrase) R.string.action_hide else R.string.action_show
                                )
                            )
                        }
                    },
                    singleLine = true
                )
                OutlinedTextField(
                    value = uriInput,
                    onValueChange = { uriInput = it },
                    label = { Text("pidesk://import?...") },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Uri
                    ),
                    maxLines = 3
                )
                feedback?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onImportUri(uriInput, passphrase)
                    .onSuccess { count -> feedback = "Imported $count host(s)" }
                    .onFailure { err -> feedback = err.message }
            }) { Text("Import") }
        },
        dismissButton = {
            TextButton(onClick = {
                onExportUri(passphrase)
                    .onSuccess { uri -> uriInput = uri; feedback = "Encrypted URI generated" }
                    .onFailure { err -> feedback = err.message }
            }) { Text("Export") }
        }
    )
}

@Composable
fun HostKeyPromptDialog(
    prompt: HostKeyPrompt,
    onApprove: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (prompt.isChanged) R.string.tofu_changed_title else R.string.tofu_unknown_title
                )
            )
        },
        text = {
            val msg = if (prompt.expectedFingerprint != null) {
                "${prompt.hostname} (${prompt.algorithm})\nExpected: ${prompt.expectedFingerprint}\nActual: ${prompt.fingerprint}"
            } else {
                "${prompt.hostname} (${prompt.algorithm})\nFingerprint: ${prompt.fingerprint}"
            }
            Text(msg)
        },
        confirmButton = {
            TextButton(onClick = onApprove) {
                Text(stringResource(R.string.tofu_trust))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
fun SudoPromptDialog(
    action: PendingSudoAction,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var sudoPassword by remember(action) { mutableStateOf("") }
    var showSudo by remember(action) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sudo_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.sudo_prompt))
                @Suppress("DEPRECATION")
                OutlinedTextField(
                    value = sudoPassword,
                    onValueChange = { sudoPassword = it },
                    label = { Text(stringResource(R.string.sudo_password_label)) },
                    visualTransformation = if (showSudo) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Password
                    ),
                    trailingIcon = {
                        IconButton(onClick = { showSudo = !showSudo }) {
                            Icon(
                                painter = painterResource(
                                    if (showSudo) R.drawable.ic_visibility_off else R.drawable.ic_visibility
                                ),
                                contentDescription = stringResource(
                                    if (showSudo) R.string.action_hide else R.string.action_show
                                )
                            )
                        }
                    },
                    singleLine = true
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = sudoPassword.isNotEmpty(),
                onClick = { onSubmit(sudoPassword) }
            ) {
                Text(stringResource(R.string.sudo_submit))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
fun RebootConfirmDialog(
    hostLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_reboot)) },
        text = { Text(stringResource(R.string.confirm_reboot_msg, hostLabel)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.action_reboot))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

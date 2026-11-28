package com.kopyolmao.clumsy.ui

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kopyolmao.clumsy.R
import com.kopyolmao.clumsy.data.ClumsyProfile
import com.kopyolmao.clumsy.data.ClumsySettings
import com.kopyolmao.clumsy.vpn.ClumsyRuntime
import com.kopyolmao.clumsy.vpn.ClumsyVpnService
import com.kopyolmao.clumsy.vpn.formatSeconds
import kotlin.math.roundToInt

@Composable
fun ClumsyScreen() {
    val context = LocalContext.current
    val configs by ClumsySettings.state.collectAsState()
    val runtime by ClumsyRuntime.state.collectAsState()
    val profile = configs.active
    val canEdit = !runtime.running

    var hasOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var delayText by remember(profile.id) {
        mutableStateOf(formatDelayInput(profile.resumeDelaySeconds))
    }
    var configMenu by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var deleteOpen by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    val overlayPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        hasOverlay = Settings.canDrawOverlays(context)
    }

    val vpnPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            ClumsyVpnService.start(context)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            message = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(ClumsySettings.exportJson().toByteArray())
                } ?: error("Cannot open the selected file")
                context.getString(R.string.export_success)
            }.getOrElse {
                context.getString(R.string.export_failed, it.message ?: "")
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            message = runCatching {
                val text = context.contentResolver.openInputStream(uri)
                    ?.bufferedReader()
                    ?.use { it.readText() }
                    ?: error("Cannot read the selected file")
                ClumsySettings.importJson(text).getOrThrow()
            }.fold(
                { context.getString(R.string.import_success, it) },
                { context.getString(R.string.import_failed, it.message ?: "") },
            )
        }
    }

    fun toggleVpn() {
        if (runtime.running) {
            ClumsyVpnService.stop(context)
            return
        }
        if (!Settings.canDrawOverlays(context)) {
            overlayPermission.launch(overlayPermissionIntent(context))
            return
        }
        val prepare = VpnService.prepare(context)
        if (prepare != null) vpnPermission.launch(prepare) else ClumsyVpnService.start(context)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(R.string.screen_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Card(
            colors = CardDefaults.cardColors(
                containerColor = when {
                    runtime.error != null -> MaterialTheme.colorScheme.errorContainer
                    runtime.filtering || runtime.blockingClient -> MaterialTheme.colorScheme.primaryContainer
                    runtime.running -> MaterialTheme.colorScheme.surfaceVariant
                    else -> MaterialTheme.colorScheme.surfaceVariant
                },
            ),
        ) {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Text(
                    text = when {
                        runtime.error != null -> stringResource(R.string.status_error, runtime.error!!)
                        runtime.blockingClient -> stringResource(R.string.status_blocking_client)
                        runtime.filtering -> stringResource(
                            R.string.status_filtering,
                            profile.clientLossPercent,
                            profile.serverLossPercent,
                            formatSeconds(runtime.remainingSeconds),
                        )
                        runtime.running -> stringResource(R.string.status_running)
                        else -> stringResource(R.string.status_stopped)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { toggleVpn() },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Text(
                        stringResource(
                            if (runtime.running) R.string.stop_vpn else R.string.start_vpn,
                        ),
                    )
                }
                if (runtime.running) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.floating_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (!hasOverlay) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                ),
            ) {
                Column(Modifier.fillMaxWidth().padding(20.dp)) {
                    Text(
                        text = stringResource(R.string.overlay_permission_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.overlay_permission_body),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { overlayPermission.launch(overlayPermissionIntent(context)) },
                    ) {
                        Text(stringResource(R.string.overlay_permission_grant))
                    }
                }
            }
        } else {
            Text(
                text = stringResource(R.string.overlay_permission_granted),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        Card {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Text(
                    text = stringResource(R.string.configurations),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (!canEdit) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.config_locked),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(
                            onClick = { configMenu = true },
                            enabled = canEdit,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(profile.name)
                        }
                        DropdownMenu(
                            expanded = configMenu,
                            onDismissRequest = { configMenu = false },
                        ) {
                            configs.profiles.forEach { item ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (item.id == profile.id) "✓ ${item.name}" else item.name,
                                        )
                                    },
                                    enabled = canEdit,
                                    onClick = {
                                        ClumsySettings.selectProfile(item.id)
                                        configMenu = false
                                    },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = { ClumsySettings.addProfile() },
                        enabled = canEdit,
                    ) {
                        Text(stringResource(R.string.add_config))
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            renameText = profile.name
                            renameOpen = true
                        },
                        enabled = canEdit,
                    ) {
                        Text(stringResource(R.string.rename_config))
                    }
                    TextButton(
                        onClick = { deleteOpen = true },
                        enabled = canEdit && configs.profiles.size > 1,
                    ) {
                        Text(stringResource(R.string.delete_config))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            importLauncher.launch(arrayOf("application/json", "text/plain"))
                        },
                        enabled = canEdit,
                    ) {
                        Text(stringResource(R.string.import_config))
                    }
                    TextButton(
                        onClick = { exportLauncher.launch("clumsy-configs.json") },
                    ) {
                        Text(stringResource(R.string.export_config))
                    }
                }

                message?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        LossSlider(
            title = stringResource(R.string.client_loss),
            percent = profile.clientLossPercent,
            enabled = canEdit,
            onChange = { ClumsySettings.updateActive { p -> p.copy(clientLossPercent = it) } },
        )
        LossSlider(
            title = stringResource(R.string.server_loss),
            percent = profile.serverLossPercent,
            enabled = canEdit,
            onChange = { ClumsySettings.updateActive { p -> p.copy(serverLossPercent = it) } },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.delete_client_after_timer),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = stringResource(R.string.delete_client_after_timer_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = profile.deleteClientAfterTimer,
                enabled = canEdit,
                onCheckedChange = {
                    ClumsySettings.updateActive { p -> p.copy(deleteClientAfterTimer = it) }
                },
            )
        }

        Column {
            Text(
                text = stringResource(R.string.resume_delay),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = delayText,
                onValueChange = { input ->
                    if (canEdit && input.matches(DELAY_INPUT)) {
                        delayText = input
                        input.replace(',', '.').toFloatOrNull()?.let {
                            if (it in ClumsyProfile.MIN_RESUME_DELAY..ClumsyProfile.MAX_RESUME_DELAY) {
                                ClumsySettings.updateActive { p ->
                                    p.copy(resumeDelaySeconds = it)
                                }
                            }
                        }
                    }
                },
                enabled = canEdit,
                label = { Text(stringResource(R.string.resume_delay_hint)) },
                singleLine = true,
                supportingText = { Text("0.1 – 300 s") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.width(180.dp),
            )
        }
    }

    if (renameOpen) {
        AlertDialog(
            onDismissRequest = { renameOpen = false },
            title = { Text(stringResource(R.string.rename_config)) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.config_name)) },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        ClumsySettings.renameProfile(profile.id, renameText)
                        renameOpen = false
                    },
                    enabled = renameText.isNotBlank(),
                ) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                TextButton(onClick = { renameOpen = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (deleteOpen) {
        AlertDialog(
            onDismissRequest = { deleteOpen = false },
            title = { Text(stringResource(R.string.delete_config)) },
            text = { Text(stringResource(R.string.delete_config_confirm, profile.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        ClumsySettings.deleteProfile(profile.id)
                        deleteOpen = false
                    },
                ) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteOpen = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun LossSlider(
    title: String,
    percent: Int,
    enabled: Boolean,
    onChange: (Int) -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = stringResource(R.string.loss_value, percent),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
        Slider(
            value = percent.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            enabled = enabled,
            valueRange = 0f..100f,
            steps = 99,
        )
    }
}

private fun overlayPermissionIntent(context: android.content.Context): Intent =
    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).setData(
        android.net.Uri.parse("package:${context.packageName}"),
    )

private val DELAY_INPUT = Regex("""^\d{0,3}([.,]\d{0,2})?""")

private fun formatDelayInput(value: Float): String =
    if (value == value.toInt().toFloat()) value.toInt().toString() else value.toString()

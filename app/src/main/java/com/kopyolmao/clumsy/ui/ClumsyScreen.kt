package com.kopyolmao.clumsy.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kopyolmao.clumsy.R
import com.kopyolmao.clumsy.data.ClumsyProfile
import com.kopyolmao.clumsy.data.ClumsySettings
import com.kopyolmao.clumsy.data.EffectMode
import com.kopyolmao.clumsy.data.OverlaySettings
import com.kopyolmao.clumsy.data.UiSettings
import com.kopyolmao.clumsy.vpn.ClumsyRuntime
import com.kopyolmao.clumsy.vpn.ClumsyVpnService
import com.kopyolmao.clumsy.vpn.formatSeconds
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
private fun ClumsyHome(onOpenDrawer: () -> Unit) {
    val context = LocalContext.current
    val configs by ClumsySettings.state.collectAsState()
    val runtime by ClumsyRuntime.state.collectAsState()
    val profile = configs.active
    val canEdit = !runtime.filtering && !runtime.blockingClient

    var hasOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var delayText by remember(profile.id) {
        mutableStateOf(formatDelayInput(profile.resumeDelaySeconds))
    }
    var configMenu by remember { mutableStateOf(false) }
    var modeMenu by remember { mutableStateOf(false) }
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
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onOpenDrawer) {
                Text("☰")
            }
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
            )
        }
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.configurations),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "${configs.profiles.size} / ${ClumsySettings.MAX_PROFILES}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!canEdit) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.config_locked),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.config_overlay_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
                        enabled = canEdit && configs.profiles.size < ClumsySettings.MAX_PROFILES,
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

                val overlayCount = configs.profiles.count { it.showInOverlay }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.show_in_floating),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = stringResource(R.string.show_in_floating_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (profile.showInOverlay && overlayCount <= 1) {
                            Text(
                                text = stringResource(R.string.show_in_floating_last),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = profile.showInOverlay,
                        enabled = canEdit && (profile.showInOverlay || overlayCount > 1),
                        onCheckedChange = { checked ->
                            ClumsySettings.updateActive { p ->
                                p.copy(showInOverlay = checked)
                            }
                        },
                    )
                }
            }
        }

        Column {
            Text(
                text = stringResource(R.string.effect_mode),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(8.dp))
            Box {
                OutlinedButton(
                    onClick = { modeMenu = true },
                    enabled = canEdit,
                ) {
                    Text(effectModeLabel(profile.mode))
                }
                DropdownMenu(
                    expanded = modeMenu,
                    onDismissRequest = { modeMenu = false },
                ) {
                    EffectMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(effectModeLabel(mode)) },
                            enabled = canEdit,
                            onClick = {
                                ClumsySettings.updateActive { p -> p.copy(mode = mode) }
                                modeMenu = false
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.effect_mode_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        when (profile.mode) {
            EffectMode.DROP -> {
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
            }

            EffectMode.LAG -> {
                EffectSlider(
                    title = stringResource(R.string.effect_client_lag),
                    value = profile.clientLagMs,
                    range = ClumsyProfile.MIN_LAG_MS.toFloat()..ClumsyProfile.MAX_LAG_MS.toFloat(),
                    unit = stringResource(R.string.unit_ms),
                    enabled = canEdit,
                    onChange = { ClumsySettings.updateActive { p -> p.copy(clientLagMs = it) } },
                )
                EffectSlider(
                    title = stringResource(R.string.effect_server_lag),
                    value = profile.serverLagMs,
                    range = ClumsyProfile.MIN_LAG_MS.toFloat()..ClumsyProfile.MAX_LAG_MS.toFloat(),
                    unit = stringResource(R.string.unit_ms),
                    enabled = canEdit,
                    onChange = { ClumsySettings.updateActive { p -> p.copy(serverLagMs = it) } },
                )
            }

            EffectMode.THROTTLE -> EffectSlider(
                title = stringResource(R.string.effect_throttle),
                value = profile.throttleKbps,
                range = ClumsyProfile.MIN_THROTTLE_KBPS.toFloat()..2_048f,
                unit = stringResource(R.string.unit_kbps),
                enabled = canEdit,
                onChange = { ClumsySettings.updateActive { p -> p.copy(throttleKbps = it) } },
            )

            EffectMode.REORDER -> EffectSlider(
                title = stringResource(R.string.effect_reorder),
                value = profile.reorderPercent,
                range = 0f..100f,
                unit = "%",
                enabled = canEdit,
                onChange = { ClumsySettings.updateActive { p -> p.copy(reorderPercent = it) } },
            )

            EffectMode.DUPLICATE -> EffectSlider(
                title = stringResource(R.string.effect_duplicate),
                value = profile.duplicatePercent,
                range = 0f..100f,
                unit = "%",
                enabled = canEdit,
                onChange = { ClumsySettings.updateActive { p -> p.copy(duplicatePercent = it) } },
            )

            EffectMode.TAMPER -> EffectSlider(
                title = stringResource(R.string.effect_tamper),
                value = profile.tamperPercent,
                range = 0f..100f,
                unit = "%",
                enabled = canEdit,
                onChange = { ClumsySettings.updateActive { p -> p.copy(tamperPercent = it) } },
            )
        }

        if (profile.mode != EffectMode.DROP) {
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
                    onCheckedChange = { checked ->
                        ClumsySettings.updateActive { p ->
                            p.copy(deleteClientAfterTimer = checked)
                        }
                    },
                )
            }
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

@Composable
private fun EffectSlider(
    title: String,
    value: Int,
    range: ClosedFloatingPointRange<Float>,
    unit: String,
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
                text = "$value $unit",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            enabled = enabled,
            valueRange = range,
        )
    }
}

@Composable
private fun effectModeLabel(mode: EffectMode): String = stringResource(
    when (mode) {
        EffectMode.DROP -> R.string.mode_drop
        EffectMode.LAG -> R.string.mode_lag
        EffectMode.THROTTLE -> R.string.mode_throttle
        EffectMode.REORDER -> R.string.mode_reorder
        EffectMode.DUPLICATE -> R.string.mode_duplicate
        EffectMode.TAMPER -> R.string.mode_tamper
    },
)

private fun overlayPermissionIntent(context: android.content.Context): Intent =
    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).setData(
        android.net.Uri.parse("package:${context.packageName}"),
    )

private fun batteryOptimizationIntent(context: Context): Intent =
    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).setData(
        Uri.parse("package:${context.packageName}"),
    )

private val DELAY_INPUT = Regex("""^\d{0,3}([.,]\d{0,2})?""")

private fun formatDelayInput(value: Float): String =
    if (value == value.toInt().toFloat()) value.toInt().toString() else value.toString()

private enum class AppScreen { Home, Settings }

@Composable
fun ClumsyScreen() {
    val context = LocalContext.current
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var screen by remember { mutableStateOf(AppScreen.Home) }
    var aboutOpen by remember { mutableStateOf(false) }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(windowInsets = WindowInsets.safeDrawing) {
                Spacer(Modifier.height(24.dp))
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
                Spacer(Modifier.height(16.dp))
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.settings)) },
                    selected = screen == AppScreen.Settings,
                    onClick = {
                        scope.launch { drawerState.close() }
                        screen = AppScreen.Settings
                    },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.about)) },
                    selected = false,
                    onClick = {
                        scope.launch { drawerState.close() }
                        aboutOpen = true
                    },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.developer)) },
                    selected = false,
                    onClick = {
                        scope.launch { drawerState.close() }
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://github.com/kopyolmao"),
                                ),
                            )
                        }
                    },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        },
    ) {
        when (screen) {
            AppScreen.Home -> ClumsyHome(
                onOpenDrawer = { scope.launch { drawerState.open() } },
            )
            AppScreen.Settings -> SettingsScreen(
                onOpenDrawer = { scope.launch { drawerState.open() } },
                onBack = { screen = AppScreen.Home },
            )
        }
    }

    if (aboutOpen) {
        AboutDialog(onDismiss = { aboutOpen = false })
    }
}

@Composable
private fun SettingsScreen(
    onOpenDrawer: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val ui by UiSettings.state.collectAsState()
    var holdText by remember { mutableStateOf(formatDelayInput(ui.holdSeconds)) }
    val powerManager = remember { context.getSystemService(PowerManager::class.java) }
    var batteryIgnored by remember {
        mutableStateOf(
            powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true,
        )
    }
    val batteryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        batteryIgnored = powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onOpenDrawer) { Text("☰") }
            TextButton(onClick = onBack) { Text(stringResource(R.string.back)) }
        }
        Text(
            text = stringResource(R.string.settings),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )

        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(
                    text = stringResource(R.string.battery_optimization),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.battery_optimization_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                if (batteryIgnored) {
                    Text(
                        text = stringResource(R.string.battery_optimization_disabled),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                batteryLauncher.launch(batteryOptimizationIntent(context))
                            }.onFailure {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                                    )
                                }
                            }
                        },
                    ) {
                        Text(stringResource(R.string.battery_optimization_disable))
                    }
                }
            }
        }

        Text(
            text = stringResource(R.string.button_color),
            style = MaterialTheme.typography.titleMedium,
        )
        ColorChoices(
            selected = ui.buttonColor,
            colors = BUTTON_COLORS,
            onSelect = UiSettings::updateButtonColor,
        )

        Text(
            text = stringResource(R.string.timer_color),
            style = MaterialTheme.typography.titleMedium,
        )
        ColorChoices(
            selected = ui.timerColor,
            colors = TIMER_COLORS,
            onSelect = UiSettings::updateTimerColor,
        )

        Text(
            text = stringResource(R.string.hold_to_move),
            style = MaterialTheme.typography.titleMedium,
        )
        OutlinedTextField(
            value = holdText,
            onValueChange = { input ->
                if (input.matches(DELAY_INPUT)) {
                    holdText = input
                    input.replace(',', '.').toFloatOrNull()?.let {
                        if (it in OverlaySettings.MIN_HOLD_SECONDS..OverlaySettings.MAX_HOLD_SECONDS) {
                            UiSettings.updateHoldSeconds(it)
                        }
                    }
                }
            },
            label = { Text(stringResource(R.string.hold_seconds)) },
            singleLine = true,
            supportingText = { Text("0.5 – 30 s") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.width(180.dp),
        )
        Text(
            text = stringResource(
                R.string.hold_help,
                formatDelayInput(ui.holdSeconds),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ColorChoices(
    selected: Int,
    colors: List<Int>,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        colors.forEach { color ->
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color(color))
                    .border(
                        width = if (color == selected) 3.dp else 1.dp,
                        color = if (color == selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outline
                        },
                        shape = CircleShape,
                    )
                    .clickable { onSelect(color) },
            )
        }
    }
}

@Composable
private fun AboutDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val version = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.about_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.about_body))
                Text(stringResource(R.string.version_label, version))
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

private val BUTTON_COLORS = listOf(
    0xCC161616.toInt(),
    0xCC0D47A1.toInt(),
    0xCC1B5E20.toInt(),
    0xCC4A148C.toInt(),
    0xCCB71C1C.toInt(),
    0xCCE65100.toInt(),
    0xCC004D40.toInt(),
    0xCC37474F.toInt(),
)

private val TIMER_COLORS = listOf(
    0xFFFFEB3B.toInt(),
    0xFFFFFFFF.toInt(),
    0xFF69F0AE.toInt(),
    0xFFFFAB40.toInt(),
    0xFFFF4081.toInt(),
    0xFF40C4FF.toInt(),
    0xFFB388FF.toInt(),
    0xFFFFD180.toInt(),
)

package com.kopyolmao.clumsy.ui

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.kopyolmao.clumsy.R
import com.kopyolmao.clumsy.data.ClumsySettings
import com.kopyolmao.clumsy.vpn.ClumsyRuntime
import com.kopyolmao.clumsy.vpn.ClumsyVpnService
import com.kopyolmao.clumsy.vpn.formatSeconds
import kotlin.math.roundToInt

@Composable
fun ClumsyScreen() {
    val context = LocalContext.current
    val config by ClumsySettings.config.collectAsState()
    val runtime by ClumsyRuntime.state.collectAsState()
    var hasOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var delayText by remember { mutableStateOf(formatDelayInput(config.resumeDelaySeconds)) }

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
                    runtime.filtering -> MaterialTheme.colorScheme.primaryContainer
                    runtime.running -> MaterialTheme.colorScheme.surfaceVariant
                    else -> MaterialTheme.colorScheme.surfaceVariant
                },
            ),
        ) {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Text(
                    text = when {
                        runtime.error != null -> stringResource(R.string.status_error, runtime.error!!)
                        runtime.filtering -> stringResource(
                            R.string.status_filtering,
                            config.clientLossPercent,
                            config.serverLossPercent,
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

        LossSlider(
            title = stringResource(R.string.client_loss),
            percent = config.clientLossPercent,
            onChange = { ClumsySettings.updateClientLoss(it) },
        )
        LossSlider(
            title = stringResource(R.string.server_loss),
            percent = config.serverLossPercent,
            onChange = { ClumsySettings.updateServerLoss(it) },
        )

        Column {
            Text(
                text = stringResource(R.string.resume_delay),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = delayText,
                onValueChange = { input ->
                    if (input.matches(DELAY_INPUT)) {
                        delayText = input
                        input.replace(',', '.').toFloatOrNull()?.let {
                            if (it in 0.1f..300f) ClumsySettings.updateResumeDelay(it)
                        }
                    }
                },
                label = { Text(stringResource(R.string.resume_delay_hint)) },
                singleLine = true,
                supportingText = { Text("0.1 – 300 s") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.width(180.dp),
            )
        }
    }
}

@Composable
private fun LossSlider(
    title: String,
    percent: Int,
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

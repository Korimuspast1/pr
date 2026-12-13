package com.scanner.app.ui.license

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scanner.app.security.LicenseState
import com.scanner.app.ui.components.PillButton
import com.scanner.app.ui.icons.ScanIcons
import com.scanner.app.ui.theme.MonoScanPalette
import kotlinx.coroutines.launch

/**
 * Activation / paywall screen. Shown as the start destination until the guard
 * reports a valid licence; once [LicenseState.licensed] flips the nav host
 * switches to the gallery.
 */
@Composable
fun LicenseScreen(
    state: LicenseState,
    onActivateToken: (String) -> Unit,
    onActivateAccount: (String, String) -> Unit,
    onRetry: () -> Unit,
    onContinueOffline: () -> Unit,
) {
    var token by rememberSaveable { mutableStateOf("") }
    var identity by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var busy by rememberSaveable { mutableStateOf(false) }
    var mode by rememberSaveable { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MonoScanPalette.Black)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "MONOSCAN 3D",
            color = MonoScanPalette.Neon,
            fontSize = 13.sp,
            letterSpacing = 5.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(20.dp))
        Text(
            if (state.licensed) "PRO ACTIVE" else "UNLOCK PRO",
            color = MonoScanPalette.TextPrimary,
            fontSize = 26.sp,
            letterSpacing = 2.sp,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = when {
                state.licensed -> "Licence verified on this device."
                state.offline && state.result.name == "OK" -> "Running on the offline lease."
                else -> state.result.userMessage
            },
            color = if (state.licensed) MonoScanPalette.Success else MonoScanPalette.TextSecondary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            lineHeight = 19.sp,
        )

        Spacer(Modifier.height(22.dp))
        DeviceCard(state)

        Spacer(Modifier.height(18.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
                label = "Licence key",
                onClick = { mode = 0 },
                filled = mode == 0,
                modifier = Modifier.weight(1f),
            )
            PillButton(
                label = "Account",
                onClick = { mode = 1 },
                filled = mode == 1,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(14.dp))
        if (mode == 0) {
            OutlinedTextField(
                value = token,
                onValueChange = { token = it.trim() },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("LIC1.…", color = MonoScanPalette.TextDisabled) },
                singleLine = false,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MonoScanPalette.Neon,
                    unfocusedBorderColor = MonoScanPalette.Stroke,
                    focusedTextColor = MonoScanPalette.TextPrimary,
                    unfocusedTextColor = MonoScanPalette.TextPrimary,
                ),
            )
            Spacer(Modifier.height(12.dp))
            PillButton(
                label = if (busy) "Verifying…" else "Activate",
                onClick = {
                    if (!busy && token.isNotBlank()) {
                        busy = true
                        scope.launch {
                            onActivateToken(token)
                            busy = false
                        }
                    }
                },
                enabled = !busy && token.isNotBlank(),
                icon = ScanIcons.Bolt,
                filled = true,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            OutlinedTextField(
                value = identity,
                onValueChange = { identity = it.trim() },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Email or user id", color = MonoScanPalette.TextDisabled) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MonoScanPalette.Neon,
                    unfocusedBorderColor = MonoScanPalette.Stroke,
                    focusedTextColor = MonoScanPalette.TextPrimary,
                    unfocusedTextColor = MonoScanPalette.TextPrimary,
                ),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Password", color = MonoScanPalette.TextDisabled) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MonoScanPalette.Neon,
                    unfocusedBorderColor = MonoScanPalette.Stroke,
                    focusedTextColor = MonoScanPalette.TextPrimary,
                    unfocusedTextColor = MonoScanPalette.TextPrimary,
                ),
            )
            Spacer(Modifier.height(12.dp))
            PillButton(
                label = if (busy) "Signing in…" else "Sign in & activate",
                onClick = {
                    if (!busy && identity.isNotBlank() && password.isNotEmpty()) {
                        busy = true
                        scope.launch {
                            onActivateAccount(identity, password)
                            busy = false
                        }
                    }
                },
                enabled = !busy && identity.isNotBlank() && password.isNotEmpty(),
                filled = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (state.checked && !state.licensed) {
            Spacer(Modifier.height(10.dp))
            PillButton(
                label = "Retry licence check",
                onClick = onRetry,
                icon = ScanIcons.SettingsInputAntenna,
                modifier = Modifier.fillMaxWidth(),
            )
            if (state.offline || state.result.name == "NO_NETWORK") {
                Spacer(Modifier.height(8.dp))
                PillButton(
                    label = "Continue with offline lease",
                    onClick = onContinueOffline,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Spacer(Modifier.height(18.dp))
        Text(
            "Purchases are verified by an Ed25519 signature bound to this " +
                "device. Modifying the APK or the local licence data invalidates " +
                "it — no purchase emulator can mint one.",
            color = MonoScanPalette.TextDisabled,
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            lineHeight = 16.sp,
        )
    }
}

@Composable
private fun DeviceCard(state: LicenseState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MonoScanPalette.Surface)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state.licensed) {
                Text("●", color = MonoScanPalette.Success, fontSize = 12.sp)
            } else {
                Text("○", color = MonoScanPalette.TextDisabled, fontSize = 12.sp)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                "DEVICE FINGERPRINT",
                color = MonoScanPalette.TextSecondary,
                fontSize = 10.sp,
                letterSpacing = 2.sp,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            state.deviceFingerprint.ifEmpty { "unavailable" },
            color = MonoScanPalette.TextPrimary,
            fontSize = 14.sp,
            letterSpacing = 1.sp,
        )
        if (state.licensed) {
            Spacer(Modifier.height(10.dp))
            Text(
                buildString {
                    if (state.sku.isNotEmpty()) append("SKU ${state.sku.uppercase()} · ")
                    if (state.perpetual) {
                        append("perpetual")
                    } else if (state.daysRemaining >= 0) {
                        append("${state.daysRemaining} days left")
                    }
                    if (state.offline) append(" · offline")
                },
                color = MonoScanPalette.Neon,
                fontSize = 11.sp,
                letterSpacing = 1.sp,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (state.hardwareBacked) {
                "Keystore-backed device key"
            } else {
                "Software-stored device key"
            },
            color = MonoScanPalette.TextDisabled,
            fontSize = 10.sp,
        )
        if (state.keyIds.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                "anchors ${state.keyIds}",
                color = MonoScanPalette.TextDisabled,
                fontSize = 9.sp,
                maxLines = 1,
            )
        }
    }
}

/** Shown while the very first licence check is running. */
@Composable
fun LicenseSplash() {
    Box(modifier = Modifier.fillMaxSize().background(MonoScanPalette.Black), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp), color = MonoScanPalette.Neon)
            Spacer(Modifier.height(14.dp))
            Text(
                "CHECKING LICENCE",
                color = MonoScanPalette.TextSecondary,
                fontSize = 11.sp,
                letterSpacing = 3.sp,
            )
        }
    }
}

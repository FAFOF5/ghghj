package com.routepulse.driver.ui.screens

import android.Manifest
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.routepulse.driver.data.model.AppLanguage
import com.routepulse.driver.data.model.AppSettings
import com.routepulse.driver.data.model.AppThemeMode
import com.routepulse.driver.data.model.OverlayStartMode
import com.routepulse.driver.data.model.SortOrder
import com.routepulse.driver.data.model.WhatsAppTarget
import com.routepulse.driver.ui.strings.AppStrings
import com.routepulse.driver.ui.theme.AppColors
import com.routepulse.driver.util.PhoneUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    s: AppStrings,
    currentSettings: AppSettings,
    onBack: () -> Unit,
    onSave: (AppSettings) -> Unit,
    onRemoveIgnored: (String) -> Unit,
    onStartNewDay: () -> Unit,
    onRequestRuntimePermissions: () -> Unit,
    onTestOverlay: () -> Unit = {}
) {
    val context = LocalContext.current

    var themeMode by remember(currentSettings) { mutableStateOf(currentSettings.themeMode) }
    var language by remember(currentSettings) { mutableStateOf(currentSettings.language) }
    var maxAttempts by remember(currentSettings) { mutableStateOf(currentSettings.maxAttempts.toString()) }
    var autoHideMax by remember(currentSettings) { mutableStateOf(currentSettings.autoHideMaxAttempts) }
    var reminderMin by remember(currentSettings) { mutableStateOf(currentSettings.callbackReminderMinutes.toString()) }
    var enableRingAlert by remember(currentSettings) { mutableStateOf(currentSettings.enableRingAlert) }
    var ringAlertSec by remember(currentSettings) { mutableStateOf(currentSettings.ringAlertSeconds.toString()) }
    var seqCountdownSec by remember(currentSettings) { mutableStateOf(currentSettings.sequentialCountdownSeconds.toString()) }
    var overlayEnabled by remember(currentSettings) { mutableStateOf(currentSettings.overlayEnabled) }
    var overlayStartMode by remember(currentSettings) { mutableStateOf(currentSettings.overlayStartMode) }
    var sortOrder by remember(currentSettings) { mutableStateOf(currentSettings.sortOrder) }
    var whatsappTarget by remember(currentSettings) { mutableStateOf(currentSettings.whatsappTarget) }
    var newNumberLabel by remember(currentSettings) { mutableStateOf(currentSettings.newNumberLabel) }
    var regionsText by remember(currentSettings) { mutableStateOf(currentSettings.regions.joinToString("\n")) }
    var reasonsText by remember(currentSettings) { mutableStateOf(currentSettings.noAnswerReasons.joinToString("\n")) }
    var scenarios by remember(currentSettings) { mutableStateOf(currentSettings.whatsappScenarios) }
    var showNewDayConfirm by remember { mutableStateOf(false) }

    val hasOverlay = PhoneUtils.hasOverlayPermission(context)
    val hasPhoneState = PhoneUtils.hasPermission(context, Manifest.permission.READ_PHONE_STATE)
    val hasCallLog = PhoneUtils.hasPermission(context, Manifest.permission.READ_CALL_LOG)
    val hasCallPhone = PhoneUtils.hasPermission(context, Manifest.permission.CALL_PHONE)
    val hasNotif = PhoneUtils.hasNotificationPermission(context)
    val ignoringBattery = PhoneUtils.isIgnoringBatteryOptimizations(context)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(s.settingsTitle, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = s.close)
                    }
                },
                actions = {
                    Button(
                        onClick = {
                            onSave(
                                currentSettings.copy(
                                    themeMode = themeMode,
                                    language = language,
                                    maxAttempts = maxAttempts.toIntOrNull()?.coerceIn(1, 20) ?: 3,
                                    autoHideMaxAttempts = autoHideMax,
                                    callbackReminderMinutes = reminderMin.toIntOrNull()?.coerceIn(5, 1440) ?: 120,
                                    enableRingAlert = enableRingAlert,
                                    ringAlertSeconds = ringAlertSec.toIntOrNull()?.coerceIn(5, 120) ?: 20,
                                    sequentialCountdownSeconds = seqCountdownSec.toIntOrNull()?.coerceIn(1, 10) ?: 2,
                                    overlayEnabled = overlayEnabled,
                                    overlayStartMode = overlayStartMode,
                                    sortOrder = sortOrder,
                                    whatsappTarget = whatsappTarget,
                                    newNumberLabel = newNumberLabel.trim().ifEmpty { AppSettings().newNumberLabel },
                                    regions = regionsText.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                                    noAnswerReasons = reasonsText.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                                    whatsappScenarios = scenarios
                                )
                            )
                            onBack()
                        },
                        modifier = Modifier.padding(end = 8.dp)
                    ) { Text(s.save) }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Permissions Health Check
            SectionTitle(s.permissionsHealth)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PermissionRow(s.permOverlay, hasOverlay, s) { PhoneUtils.openOverlaySettings(context) }
                    PermissionRow(s.permPhoneState, hasPhoneState, s) { onRequestRuntimePermissions() }
                    PermissionRow(s.permCallLog, hasCallLog, s) { onRequestRuntimePermissions() }
                    PermissionRow(s.permCallPhone, hasCallPhone, s) { onRequestRuntimePermissions() }
                    PermissionRow(s.permNotifications, hasNotif, s) { onRequestRuntimePermissions() }
                    PermissionRow(s.permBattery, ignoringBattery, s) { PhoneUtils.openBatterySettings(context) }
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = onTestOverlay,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (language == AppLanguage.AR) "تجربة النافذة العائمة الآن" else "Test Floating Overlay Now")
                    }
                }
            }

            // Language & Theme
            SectionTitle(s.language)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = language == AppLanguage.AR,
                    onClick = { language = AppLanguage.AR },
                    label = { Text("العربية") }
                )
                FilterChip(
                    selected = language == AppLanguage.EN,
                    onClick = { language = AppLanguage.EN },
                    label = { Text("English") }
                )
            }

            SectionTitle(s.themeMode)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = themeMode == AppThemeMode.AUTO,
                    onClick = { themeMode = AppThemeMode.AUTO },
                    label = { Text(s.themeAuto) }
                )
                FilterChip(
                    selected = themeMode == AppThemeMode.LIGHT,
                    onClick = { themeMode = AppThemeMode.LIGHT },
                    label = { Text(s.themeLight) }
                )
                FilterChip(
                    selected = themeMode == AppThemeMode.DARK,
                    onClick = { themeMode = AppThemeMode.DARK },
                    label = { Text(s.themeDark) }
                )
            }

            SectionTitle(if (language == AppLanguage.AR) "ترتيب القائمة / الاتصال المتتابع" else "List & Auto-Dial Order")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = sortOrder == SortOrder.OLDEST_FIRST,
                    onClick = { sortOrder = SortOrder.OLDEST_FIRST },
                    label = { Text(if (language == AppLanguage.AR) "الأقدم أولاً" else "Oldest First") }
                )
                FilterChip(
                    selected = sortOrder == SortOrder.NEWEST_FIRST,
                    onClick = { sortOrder = SortOrder.NEWEST_FIRST },
                    label = { Text(if (language == AppLanguage.AR) "الأحدث أولاً" else "Newest First") }
                )
            }

            SectionTitle(if (language == AppLanguage.AR) "تطبيق واتساب المفضل" else "Preferred WhatsApp App")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = whatsappTarget == WhatsAppTarget.REGULAR,
                    onClick = { whatsappTarget = WhatsAppTarget.REGULAR },
                    label = { Text(if (language == AppLanguage.AR) "العادي (الرسمي)" else "Regular") }
                )
                FilterChip(
                    selected = whatsappTarget == WhatsAppTarget.BUSINESS,
                    onClick = { whatsappTarget = WhatsAppTarget.BUSINESS },
                    label = { Text(if (language == AppLanguage.AR) "الأعمال" else "Business") }
                )
                FilterChip(
                    selected = whatsappTarget == WhatsAppTarget.ASK,
                    onClick = { whatsappTarget = WhatsAppTarget.ASK },
                    label = { Text(if (language == AppLanguage.AR) "اسألني" else "Ask") }
                )
            }

            HorizontalDivider()

            // Calling & Attempts Rules
            OutlinedTextField(
                value = maxAttempts,
                onValueChange = { maxAttempts = it.filter { ch -> ch.isDigit() } },
                label = { Text(s.maxAttemptsSetting) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(s.autoHideMax, modifier = Modifier.weight(1f))
                Switch(checked = autoHideMax, onCheckedChange = { autoHideMax = it })
            }

            OutlinedTextField(
                value = reminderMin,
                onValueChange = { reminderMin = it.filter { ch -> ch.isDigit() } },
                label = { Text(s.callbackReminderMin) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = seqCountdownSec,
                onValueChange = { seqCountdownSec = it.filter { ch -> ch.isDigit() } },
                label = { Text(s.seqCountdownSec) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(s.enableRingAlert, modifier = Modifier.weight(1f))
                Switch(checked = enableRingAlert, onCheckedChange = { enableRingAlert = it })
            }

            if (enableRingAlert) {
                OutlinedTextField(
                    value = ringAlertSec,
                    onValueChange = { ringAlertSec = it.filter { ch -> ch.isDigit() } },
                    label = { Text(s.ringAlertTimer) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            HorizontalDivider()

            // Floating Overlay Settings
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(s.floatingOverlay, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Switch(checked = overlayEnabled, onCheckedChange = { overlayEnabled = it })
            }

            if (overlayEnabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = overlayStartMode == OverlayStartMode.COMPACT,
                        onClick = { overlayStartMode = OverlayStartMode.COMPACT },
                        label = { Text(s.overlayCompact) }
                    )
                    FilterChip(
                        selected = overlayStartMode == OverlayStartMode.EXPANDED,
                        onClick = { overlayStartMode = OverlayStartMode.EXPANDED },
                        label = { Text(s.overlayExpanded) }
                    )
                }
            }

            OutlinedTextField(
                value = newNumberLabel,
                onValueChange = { newNumberLabel = it },
                label = { Text(s.newNumberPhrase) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Regions & Reasons
            OutlinedTextField(
                value = regionsText,
                onValueChange = { regionsText = it },
                label = { Text(s.regionsListLabel) },
                minLines = 3,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = reasonsText,
                onValueChange = { reasonsText = it },
                label = { Text(s.noAnswerReasonsLabel) },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth()
            )

            HorizontalDivider()

            // WhatsApp Scenarios 1-6
            SectionTitle(s.waScenariosEditor)
            scenarios.forEachIndexed { idx, sc ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = sc.title,
                            onValueChange = { newTitle ->
                                scenarios = scenarios.toMutableList().also {
                                    it[idx] = sc.copy(title = newTitle)
                                }
                            },
                            label = { Text("${s.scenarioTitleHint} ${sc.id}") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = sc.message,
                            onValueChange = { newMsg ->
                                scenarios = scenarios.toMutableList().also {
                                    it[idx] = sc.copy(message = newMsg)
                                }
                            },
                            label = { Text("${s.scenarioMessageHint} ${sc.id}") },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // Ignored Numbers
            if (currentSettings.ignoredNumbers.isNotEmpty()) {
                HorizontalDivider()
                SectionTitle(s.ignoredNumbersTitle)
                currentSettings.ignoredNumbers.forEach { num ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(num)
                        TextButton(onClick = { onRemoveIgnored(num) }) {
                            Text(s.restore, color = AppColors.CallBlue)
                        }
                    }
                }
            }

            HorizontalDivider()

            // Start New Day
            OutlinedButton(
                onClick = { showNewDayConfirm = true },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.DangerRed),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.DeleteForever, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(s.startNewDay)
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showNewDayConfirm) {
        AlertDialog(
            onDismissRequest = { showNewDayConfirm = false },
            title = { Text(s.startNewDayConfirmTitle, fontWeight = FontWeight.Bold) },
            text = { Text(s.startNewDayConfirmBody) },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.DangerRed),
                    onClick = {
                        showNewDayConfirm = false
                        onStartNewDay()
                        onBack()
                    }
                ) { Text(s.confirmClear) }
            },
            dismissButton = {
                TextButton(onClick = { showNewDayConfirm = false }) { Text(s.cancel) }
            }
        )
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun PermissionRow(
    label: String,
    ok: Boolean,
    s: AppStrings,
    onGrant: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (ok) Icons.Default.CheckCircle else Icons.Default.Warning,
                contentDescription = null,
                tint = if (ok) AppColors.RegionEmerald else AppColors.UrgentAmber
            )
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.bodySmall)
        }
        if (ok) {
            Text(
                s.granted,
                style = MaterialTheme.typography.labelSmall,
                color = AppColors.RegionEmerald,
                fontWeight = FontWeight.Bold
            )
        } else {
            TextButton(onClick = onGrant) {
                Text(s.grant, fontWeight = FontWeight.Bold)
            }
        }
    }
}

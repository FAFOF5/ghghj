package com.routepulse.driver.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.routepulse.driver.data.model.AppLanguage
import com.routepulse.driver.data.model.AppSettings
import com.routepulse.driver.data.model.AppThemeMode
import com.routepulse.driver.data.model.OverlayStartMode
import com.routepulse.driver.data.model.SortOrder
import com.routepulse.driver.data.model.WhatsAppTarget
import com.routepulse.driver.data.model.WhatsAppScenario
import com.routepulse.driver.data.model.defaultWhatsAppScenarios
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "routepulse_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LANGUAGE = stringPreferencesKey("language")
        val MAX_ATTEMPTS = intPreferencesKey("max_attempts")
        val AUTO_HIDE_MAX = booleanPreferencesKey("auto_hide_max")
        val CALLBACK_REMINDER_MIN = intPreferencesKey("callback_reminder_min")
        val RING_ALERT_SEC = intPreferencesKey("ring_alert_sec")
        val ENABLE_RING_ALERT = booleanPreferencesKey("enable_ring_alert")
        val SEQ_COUNTDOWN_SEC = intPreferencesKey("seq_countdown_sec")
        val OVERLAY_ENABLED = booleanPreferencesKey("overlay_enabled")
        val OVERLAY_START_MODE = stringPreferencesKey("overlay_start_mode")
        val NEW_NUMBER_LABEL = stringPreferencesKey("new_number_label")
        val REGIONS = stringPreferencesKey("regions")
        val NO_ANSWER_REASONS = stringPreferencesKey("no_answer_reasons")
        val IGNORED_NUMBERS = stringPreferencesKey("ignored_numbers")
        val IS_AUDIT_MODE = booleanPreferencesKey("is_audit_mode")
        val WORK_DAY_NOTES = stringPreferencesKey("work_day_notes")
        val SORT_ORDER = stringPreferencesKey("sort_order")
        val WHATSAPP_TARGET = stringPreferencesKey("whatsapp_target")

        fun scenarioTitle(id: Int) = stringPreferencesKey("wa_title_$id")
        fun scenarioMsg(id: Int) = stringPreferencesKey("wa_msg_$id")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        val defaults = AppSettings()
        val scenarios = defaultWhatsAppScenarios().map { base ->
            base.copy(
                title = prefs[Keys.scenarioTitle(base.id)] ?: base.title,
                message = prefs[Keys.scenarioMsg(base.id)] ?: base.message
            )
        }
        val regions = prefs[Keys.REGIONS]
            ?.split("\n")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: defaults.regions

        val reasons = prefs[Keys.NO_ANSWER_REASONS]
            ?.split("\n")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: defaults.noAnswerReasons

        val dayNotes = prefs[Keys.WORK_DAY_NOTES]
            ?.split("\n")
            ?.mapNotNull { line ->
                val idx = line.indexOf("||")
                if (idx > 0) line.substring(0, idx) to line.substring(idx + 2) else null
            }?.toMap() ?: emptyMap()

        val ignored = prefs[Keys.IGNORED_NUMBERS]
            ?.split("\n")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()

        AppSettings(
            themeMode = runCatching {
                AppThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: defaults.themeMode.name)
            }.getOrDefault(defaults.themeMode),
            language = runCatching {
                AppLanguage.valueOf(prefs[Keys.LANGUAGE] ?: defaults.language.name)
            }.getOrDefault(defaults.language),
            maxAttempts = (prefs[Keys.MAX_ATTEMPTS] ?: defaults.maxAttempts).coerceIn(1, 20),
            autoHideMaxAttempts = prefs[Keys.AUTO_HIDE_MAX] ?: defaults.autoHideMaxAttempts,
            callbackReminderMinutes = (prefs[Keys.CALLBACK_REMINDER_MIN] ?: defaults.callbackReminderMinutes).coerceIn(5, 1440),
            ringAlertSeconds = (prefs[Keys.RING_ALERT_SEC] ?: defaults.ringAlertSeconds).coerceIn(5, 120),
            enableRingAlert = prefs[Keys.ENABLE_RING_ALERT] ?: defaults.enableRingAlert,
            sequentialCountdownSeconds = (prefs[Keys.SEQ_COUNTDOWN_SEC] ?: defaults.sequentialCountdownSeconds).coerceIn(1, 10),
            overlayEnabled = prefs[Keys.OVERLAY_ENABLED] ?: defaults.overlayEnabled,
            overlayStartMode = runCatching {
                OverlayStartMode.valueOf(prefs[Keys.OVERLAY_START_MODE] ?: defaults.overlayStartMode.name)
            }.getOrDefault(defaults.overlayStartMode),
            newNumberLabel = prefs[Keys.NEW_NUMBER_LABEL] ?: defaults.newNumberLabel,
            regions = regions,
            noAnswerReasons = reasons,
            whatsappScenarios = scenarios,
            ignoredNumbers = ignored,
            isAuditMode = prefs[Keys.IS_AUDIT_MODE] ?: false,
            workDayNotes = dayNotes,
            sortOrder = runCatching {
                SortOrder.valueOf(prefs[Keys.SORT_ORDER] ?: defaults.sortOrder.name)
            }.getOrDefault(defaults.sortOrder),
            whatsappTarget = runCatching {
                WhatsAppTarget.valueOf(prefs[Keys.WHATSAPP_TARGET] ?: defaults.whatsappTarget.name)
            }.getOrDefault(defaults.whatsappTarget)
        )
    }

    suspend fun current(): AppSettings = settingsFlow.first()

    suspend fun save(settings: AppSettings) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = settings.themeMode.name
            prefs[Keys.LANGUAGE] = settings.language.name
            prefs[Keys.MAX_ATTEMPTS] = settings.maxAttempts.coerceIn(1, 20)
            prefs[Keys.AUTO_HIDE_MAX] = settings.autoHideMaxAttempts
            prefs[Keys.CALLBACK_REMINDER_MIN] = settings.callbackReminderMinutes.coerceIn(5, 1440)
            prefs[Keys.RING_ALERT_SEC] = settings.ringAlertSeconds.coerceIn(5, 120)
            prefs[Keys.ENABLE_RING_ALERT] = settings.enableRingAlert
            prefs[Keys.SEQ_COUNTDOWN_SEC] = settings.sequentialCountdownSeconds.coerceIn(1, 10)
            prefs[Keys.OVERLAY_ENABLED] = settings.overlayEnabled
            prefs[Keys.OVERLAY_START_MODE] = settings.overlayStartMode.name
            prefs[Keys.NEW_NUMBER_LABEL] = settings.newNumberLabel.trim()
                .ifEmpty { AppSettings().newNumberLabel }
            prefs[Keys.REGIONS] = settings.regions.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")
            prefs[Keys.NO_ANSWER_REASONS] = settings.noAnswerReasons.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")
            prefs[Keys.IGNORED_NUMBERS] = settings.ignoredNumbers.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")
            prefs[Keys.IS_AUDIT_MODE] = settings.isAuditMode
            prefs[Keys.SORT_ORDER] = settings.sortOrder.name
            prefs[Keys.WHATSAPP_TARGET] = settings.whatsappTarget.name
            prefs[Keys.WORK_DAY_NOTES] = settings.workDayNotes.entries
                .filter { it.key.isNotBlank() && it.value.isNotBlank() }
                .joinToString("\n") { "${it.key}||${it.value.replace("\n", " ")}" }
            settings.whatsappScenarios.forEach { sc ->
                prefs[Keys.scenarioTitle(sc.id)] = sc.title
                prefs[Keys.scenarioMsg(sc.id)] = sc.message
            }
        }
    }

    suspend fun addIgnoredNumber(normalizedPhone: String) {
        val current = current()
        if (normalizedPhone !in current.ignoredNumbers) {
            save(current.copy(ignoredNumbers = current.ignoredNumbers + normalizedPhone))
        }
    }

    suspend fun removeIgnoredNumber(normalizedPhone: String) {
        val current = current()
        save(current.copy(ignoredNumbers = current.ignoredNumbers.filterNot { it == normalizedPhone }))
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.LANGUAGE] = language.name
        }
    }

    suspend fun setThemeMode(themeMode: AppThemeMode) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = themeMode.name
        }
    }

    suspend fun setAuditMode(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.IS_AUDIT_MODE] = enabled
        }
    }

    suspend fun saveWorkDayNote(workDay: String, note: String) {
        val current = current()
        val updated = current.workDayNotes.toMutableMap()
        val clean = note.trim()
        if (clean.isEmpty()) updated.remove(workDay) else updated[workDay] = clean
        save(current.copy(workDayNotes = updated))
    }
}

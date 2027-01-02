package com.routepulse.driver.util

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.routepulse.driver.data.model.WhatsAppTarget
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object PhoneUtils {

    /**
     * Canonical normalization so +966531234567, 00966531234567, 966-53-123-4567, and 0531234567
     * all resolve to the exact same key (last 9 digits for Saudi/GCC mobile numbers).
     */
    fun normalizePhone(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        if (digits.isEmpty()) return ""
        return when {
            digits.length >= 12 && digits.startsWith("00966") -> digits.drop(5).takeLast(9)
            digits.length >= 11 && digits.startsWith("966") -> digits.drop(3).takeLast(9)
            digits.length == 10 && digits.startsWith("0") -> digits.drop(1)
            digits.length > 9 -> digits.takeLast(9)
            else -> digits
        }
    }

    /**
     * Display format familiar to Saudi drivers (e.g., 0531234567 or raw short code like 900).
     */
    fun formatDisplayPhone(raw: String): String {
        val normalized = normalizePhone(raw)
        if (normalized.isEmpty()) return raw.trim()
        return if (normalized.length == 9 && normalized.startsWith("5")) {
            "0$normalized"
        } else {
            val digits = raw.filter { it.isDigit() }
            if (digits.isNotEmpty()) digits else raw.trim()
        }
    }

    fun toWhatsAppNumber(raw: String, defaultCountryCode: String = "966"): String {
        val normalized = normalizePhone(raw)
        return when {
            normalized.length == 9 && normalized.startsWith("5") -> "$defaultCountryCode$normalized"
            else -> raw.filter { it.isDigit() }
        }
    }

    /**
     * Parse pasted text containing multiple phone numbers separated by spaces, newlines, or commas.
     */
    fun extractNumbersFromText(text: String): List<String> {
        val regex = Regex("""\+?\d[\d\s\-()]{5,}\d|\b\d{3,6}\b""")
        return regex.findAll(text)
            .map { formatDisplayPhone(it.value) }
            .filter { normalizePhone(it).length >= 3 }
            .distinctBy { normalizePhone(it) }
            .toList()
    }

    fun placeCall(context: Context, phone: String) {
        val dialTarget = phone.filter { it.isDigit() || it == '+' }.ifEmpty { phone }
        val hasCallPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        val intent = if (hasCallPermission) {
            Intent(Intent.ACTION_CALL, Uri.parse("tel:$dialTarget"))
        } else {
            Intent(Intent.ACTION_DIAL, Uri.parse("tel:$dialTarget"))
        }.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openWhatsApp(
        context: Context,
        phone: String,
        message: String,
        target: WhatsAppTarget = WhatsAppTarget.REGULAR
    ) {
        val waNumber = toWhatsAppNumber(phone)
        if (waNumber.isEmpty()) return
        val encoded = URLEncoder.encode(message, "UTF-8")
        val uri = Uri.parse("https://wa.me/$waNumber?text=$encoded")
        val pkg = when (target) {
            WhatsAppTarget.REGULAR -> "com.whatsapp"
            WhatsAppTarget.BUSINESS -> "com.whatsapp.w4b"
            WhatsAppTarget.ASK -> null
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (pkg != null) setPackage(pkg)
        }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            if (pkg != null) {
                // Fallback to system chooser if the preferred WhatsApp variant isn't installed
                val fallback = Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    context.startActivity(fallback)
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(context, "WhatsApp not installed", Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(context, "WhatsApp not installed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun formatTime(timestamp: Long, isArabic: Boolean): String {
        if (timestamp <= 0L) return ""
        val locale = if (isArabic) Locale("ar") else Locale.ENGLISH
        return SimpleDateFormat("hh:mm a", locale).format(Date(timestamp))
    }

    fun hasOverlayPermission(context: Context): Boolean =
        Settings.canDrawOverlays(context)

    fun hasPermission(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            hasPermission(context, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun openOverlaySettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        runCatching { context.startActivity(intent) }
    }

    fun openBatterySettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        runCatching { context.startActivity(intent) }
            .onFailure {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
    }

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        runCatching { context.startActivity(intent) }
    }
}

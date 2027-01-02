package com.routepulse.driver.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.routepulse.driver.util.DateUtils

@Entity(
    tableName = "customers",
    indices = [
        Index(value = ["normalizedPhone", "workDay"], unique = true),
        Index(value = ["workDay"]),
        Index(value = ["status"]),
        Index(value = ["region"])
    ]
)
data class CustomerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val phone: String,
    val normalizedPhone: String,
    val name: String = "",
    val region: String = "",
    val status: CustomerStatus = CustomerStatus.NEW,
    val attempts: Int = 0,
    val answeredCount: Int = 0,
    val isUrgent: Boolean = false,
    val note: String = "",
    val lastCallReason: String = "",
    val lastCallAt: Long = 0L,
    val lastCallDurationSec: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val deletedFromStatus: String = "",
    val workDay: String = DateUtils.currentWorkDayKey(),
    val lastCallDirection: String = "OUTGOING",
    val auditCallCount: Int = 0
)

@Entity(
    tableName = "call_history",
    indices = [
        Index(value = ["normalizedPhone", "timestamp"])
    ]
)
data class CallHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val normalizedPhone: String,
    val timestamp: Long,
    val durationSec: Int,
    val answered: Boolean,
    val direction: String = "OUTGOING",
    val createdAt: Long = System.currentTimeMillis()
)

data class WhatsAppScenario(
    val id: Int,
    val title: String,
    val message: String
)

data class AppSettings(
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val language: AppLanguage = AppLanguage.AR,
    val maxAttempts: Int = 3,
    val autoHideMaxAttempts: Boolean = false,
    val callbackReminderMinutes: Int = 120,
    val ringAlertSeconds: Int = 20,
    val enableRingAlert: Boolean = false,
    val sequentialCountdownSeconds: Int = 2,
    val overlayEnabled: Boolean = true,
    val overlayStartMode: OverlayStartMode = OverlayStartMode.COMPACT,
    val newNumberLabel: String = "رقم جديد لم يتم الاتصال به",
    val regions: List<String> = listOf("حاكمة", "الدغارير", "مختارة", "أبو حجر", "إسكان رمادة"),
    val noAnswerReasons: List<String> = listOf("مشغول", "مغلق", "خارج التغطية", "رقم خطأ"),
    val whatsappScenarios: List<WhatsAppScenario> = defaultWhatsAppScenarios(),
    val ignoredNumbers: List<String> = emptyList(),
    val isAuditMode: Boolean = false,
    val workDayNotes: Map<String, String> = emptyMap(),
    val sortOrder: SortOrder = SortOrder.OLDEST_FIRST,
    val whatsappTarget: WhatsAppTarget = WhatsAppTarget.REGULAR
)

fun defaultWhatsAppScenarios(): List<WhatsAppScenario> = listOf(
    WhatsAppScenario(
        id = 1,
        title = "الموقع وصورة الباب",
        message = "السلام عليكم، معك مندوب التوصيل. فضلاً أرسل موقعك الحالي وصورة الباب لتسليم شحنتك."
    ),
    WhatsAppScenario(
        id = 2,
        title = "محاولات اتصال متكررة",
        message = "السلام عليكم، حاولت الاتصال بك مراراً ولم يتم الرد. الرجاء التواصل معي لتسليم شحنتك."
    ),
    WhatsAppScenario(
        id = 3,
        title = "تأكيد إلغاء الطلب",
        message = "السلام عليكم، حسب مكالمتنا بخصوص إلغاء الطلب. فضلاً أكد هنا لتحديث حالة الشحنة."
    ),
    WhatsAppScenario(
        id = 4,
        title = "سيناريو 4",
        message = ""
    ),
    WhatsAppScenario(
        id = 5,
        title = "سيناريو 5",
        message = ""
    ),
    WhatsAppScenario(
        id = 6,
        title = "سيناريو 6",
        message = ""
    )
)

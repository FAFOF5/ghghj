package com.routepulse.driver.data.model

enum class CustomerStatus {
    NEW,
    NO_ANSWER,
    ANSWERED,
    WAITING_LOCATION,
    MEETING,
    CANCELLED_VERBAL,
    MAX_ATTEMPTS,
    DELIVERED,
    DELETED
}

enum class AppThemeMode {
    AUTO,
    LIGHT,
    DARK
}

enum class AppLanguage {
    AR,
    EN
}

enum class OverlayStartMode {
    COMPACT,
    EXPANDED
}

enum class MainTab {
    ALL,
    REGIONS,
    NO_ANSWER,
    ANSWERED,
    WAITING_LOCATION,
    MEETING,
    CANCELLED,
    MAX_ATTEMPTS,
    REPEATED,
    ARCHIVE
}

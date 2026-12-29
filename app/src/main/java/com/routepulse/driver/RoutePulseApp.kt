package com.routepulse.driver

import android.app.Application
import com.routepulse.driver.call.CallStateTracker
import com.routepulse.driver.call.SequentialDialerManager
import com.routepulse.driver.data.local.AppDatabase
import com.routepulse.driver.data.local.SettingsRepository

class RoutePulseApp : Application() {

    lateinit var database: AppDatabase
        private set

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var sequentialDialerManager: SequentialDialerManager
        private set

    lateinit var callStateTracker: CallStateTracker
        private set

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getInstance(this)
        settingsRepository = SettingsRepository(this)
        sequentialDialerManager = SequentialDialerManager(
            context = this,
            customerDao = database.customerDao(),
            settingsRepository = settingsRepository
        )
        callStateTracker = CallStateTracker(
            context = this,
            customerDao = database.customerDao(),
            callHistoryDao = database.callHistoryDao(),
            settingsRepository = settingsRepository,
            sequentialDialerManager = sequentialDialerManager
        )
    }
}

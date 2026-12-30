package com.routepulse.driver

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.routepulse.driver.data.model.AppLanguage
import com.routepulse.driver.ui.screens.MainScreen
import com.routepulse.driver.ui.screens.SettingsScreen
import com.routepulse.driver.ui.strings.stringsFor
import com.routepulse.driver.ui.theme.RoutePulseTheme
import com.routepulse.driver.ui.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    private val runtimePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val app = application as RoutePulseApp
        app.registerLiveCallStateListener()
        app.callStateTracker.syncRecentCallLogOnResume()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestCorePermissions()

        val app = application as RoutePulseApp

        setContent {
            val settings by vm.settings.collectAsState()
            val strings = remember(settings.language) { stringsFor(settings.language) }
            val layoutDirection = if (settings.language == AppLanguage.AR) {
                LayoutDirection.Rtl
            } else {
                LayoutDirection.Ltr
            }
            var showSettings by remember { mutableStateOf(false) }

            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                RoutePulseTheme(themeMode = settings.themeMode) {
                    if (showSettings) {
                        SettingsScreen(
                            s = strings,
                            currentSettings = settings,
                            onBack = { showSettings = false },
                            onSave = { updated -> vm.saveSettings(updated) },
                            onRemoveIgnored = { num -> vm.removeIgnoredNumber(num) },
                            onStartNewDay = { vm.startNewDay() },
                            onRequestRuntimePermissions = { requestCorePermissions() },
                            onTestOverlay = { app.callOverlayController.showTestOverlay() }
                        )
                    } else {
                        MainScreen(
                            vm = vm,
                            s = strings,
                            onOpenSettings = { showSettings = true }
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val app = application as RoutePulseApp
        app.registerLiveCallStateListener()
        app.callStateTracker.syncRecentCallLogOnResume()
    }

    private fun requestCorePermissions() {
        val perms = mutableListOf(
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        runtimePermissionLauncher.launch(perms.toTypedArray())
    }
}

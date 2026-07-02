package com.corelink.sniffer.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.corelink.sniffer.ui.detail.DetailScreen
import com.corelink.sniffer.ui.log.LogScreen
import com.corelink.sniffer.ui.quickpoll.QuickPollScreen
import com.corelink.sniffer.ui.readpoint.ReadPointScreen
import com.corelink.sniffer.ui.settings.SettingsScreen
import com.corelink.sniffer.ui.theme.CoreLinkTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            CoreLinkTheme {
                Surface { App() }
            }
        }
    }
}

@Composable
private fun App(vm: SnifferViewModel = viewModel()) {
    val screen by vm.screen.collectAsState()
    // System back walks the in-app back stack. Settings installs its own
    // handler for the unsaved-changes prompt (A2), which takes precedence.
    BackHandler(enabled = screen != Screen.LOG && screen != Screen.SETTINGS) { vm.back() }
    when (screen) {
        Screen.LOG -> LogScreen(vm)
        Screen.SETTINGS -> SettingsScreen(vm)
        Screen.READ_POINT -> ReadPointScreen(vm)
        Screen.QUICK_POLL -> QuickPollScreen(vm)
        Screen.DETAIL -> {
            val frame by vm.selected.collectAsState()
            val f = frame
            if (f == null) vm.back() else DetailScreen(f, vm.profile, onBack = { vm.back() })
        }
    }
}

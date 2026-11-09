package com.example.cloudserver

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.cloudserver.presentation.CloudDockApp
import com.example.cloudserver.service.LocalNetworkAccess
import com.example.cloudserver.ui.theme.CloudserverTheme

class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        requestLocalNetworkPermission()
    }
    private val localNetworkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            requestLocalNetworkPermission()
        }
        setContent {
            val preferences = remember { getSharedPreferences("appearance", MODE_PRIVATE) }
            var dynamicColor by remember { mutableStateOf(preferences.getBoolean("dynamic_color", true)) }
            var darkMode by remember { mutableStateOf(preferences.getBoolean("dark_mode", false)) }
            val systemDark = isSystemInDarkTheme()
            CloudserverTheme(darkTheme = darkMode || systemDark, dynamicColor = dynamicColor) {
                CloudDockApp(
                    dynamicColor = dynamicColor,
                    darkMode = darkMode,
                    onDynamicColorChange = {
                        dynamicColor = it
                        preferences.edit().putBoolean("dynamic_color", it).apply()
                    },
                    onDarkModeChange = {
                        darkMode = it
                        preferences.edit().putBoolean("dark_mode", it).apply()
                    }
                )
            }
        }
    }

    private fun requestLocalNetworkPermission() {
        if (LocalNetworkAccess.isRequired && !LocalNetworkAccess.isGranted(this)) {
            localNetworkPermission.launch(LocalNetworkAccess.PERMISSION)
        }
    }
}

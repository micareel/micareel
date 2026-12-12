package com.lagradost.micareel

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.lagradost.cloudstream4.theme.CloudStreamTheme
import com.lagradost.cloudstream4.theme.CloudStreamThemeMode

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val prefs = AndroidNetworkConfig.preferences(this)
        val savedTheme = CloudStreamThemeMode.entries.firstOrNull {
            it.name == prefs.getString("android_theme_mode", CloudStreamThemeMode.Dark.name)
        } ?: CloudStreamThemeMode.Dark

        setContent {
            var themeMode by remember { mutableStateOf(savedTheme) }
            CloudStreamTheme(mode = themeMode) {
                MicaReelAndroidRoot(
                    themeMode = themeMode,
                    onThemeModeChange = { next ->
                        themeMode = next
                        prefs.edit().putString("android_theme_mode", next.name).apply()
                    },
                )
            }
        }
    }
}

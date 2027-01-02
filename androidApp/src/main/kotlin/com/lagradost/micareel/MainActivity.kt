package com.lagradost.micareel

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.lagradost.cloudstream4.theme.CloudStreamTheme
import com.lagradost.cloudstream4.theme.CloudStreamThemeMode
import java.io.File

class MainActivity : AppCompatActivity() {
    companion object {
        @Volatile
        var isVideoPlaying: Boolean = false
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (isVideoPlaying && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            runCatching {
                val params = android.app.PictureInPictureParams.Builder()
                    .setAspectRatio(android.util.Rational(16, 9))
                    .build()
                enterPictureInPictureMode(params)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Do not expose Activity to third-party .cs3 plugins so they cannot show their own donation popups.
        com.lagradost.cloudstream3.CommonActivity.activity = null
        enableEdgeToEdge()
        handleIncomingCs3Intent(intent)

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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingCs3Intent(intent)
    }

    private fun handleIncomingCs3Intent(intent: Intent?) {
        val uri = intent?.data ?: return
        val rawName = uri.lastPathSegment?.substringAfterLast('/') ?: return
        val isCs3 = rawName.endsWith(".cs3", ignoreCase = true) ||
            uri.toString().contains(".cs3", ignoreCase = true)
        if (!isCs3) return

        val safeName = rawName.substringAfterLast(':')
            .let { if (it.endsWith(".cs3", ignoreCase = true)) it else "$it.cs3" }
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
        runCatching {
            val extDir = File(File(filesDir, "MicaReel"), "Extensions").apply { mkdirs() }
            val dest = File(extDir, safeName)
            contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            Toast.makeText(this, "Installed extension: $safeName", Toast.LENGTH_SHORT).show()
        }.onFailure { err ->
            Toast.makeText(this, "Failed to import .cs3: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }
}

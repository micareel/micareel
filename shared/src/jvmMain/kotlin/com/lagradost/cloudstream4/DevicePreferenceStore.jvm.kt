package com.lagradost.cloudstream4

import androidx.compose.runtime.Composable

internal val settings: AppSettings by lazy { AppSettings() }

@Composable
actual fun rememberAppSettings(): AppSettings {
    return settings
}

fun AppSettings(): AppSettings {
    return AppSettings(preferences = FilePreferenceStore())
}

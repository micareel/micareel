@file:Suppress("unused", "UNUSED_PARAMETER")

package com.lagradost.cloudstream3

import android.app.Activity

object CommonActivity {
    @JvmStatic
    var activity: Activity? = Activity()

    @JvmStatic
    fun showToast(message: String?, duration: Int? = null) {
        if (!message.isNullOrBlank()) println("Toast: $message")
    }
}

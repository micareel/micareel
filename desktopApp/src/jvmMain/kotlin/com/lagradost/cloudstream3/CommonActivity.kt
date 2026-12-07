@file:Suppress("unused", "UNUSED_PARAMETER")

package com.lagradost.cloudstream3

import android.app.Activity

object CommonActivity {
    var activity: Activity? = Activity()

    fun showToast(message: String?, duration: Int? = null) {
        if (!message.isNullOrBlank()) println("Toast: $message")
    }
}

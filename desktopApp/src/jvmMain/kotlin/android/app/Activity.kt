@file:Suppress("unused", "UNUSED_PARAMETER")

package android.app

import android.content.Context
import android.content.Intent

open class Application : Context() {
    open fun onCreate() {}
}

open class Activity : Context() {
    open fun runOnUiThread(action: Runnable) {
        action.run()
    }
    open fun finish() {}
    open fun startActivity(intent: Intent?) {}
    open fun getIntent(): Intent = Intent()
}

open class Dialog(val context: Context) {
    open fun show() {}
    open fun dismiss() {}
    open fun cancel() {}
    open fun setCancelable(flag: Boolean) {}
}

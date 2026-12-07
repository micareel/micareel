@file:Suppress("unused", "UNUSED_PARAMETER")

package androidx.fragment.app

import android.app.Activity

open class FragmentActivity : Activity() {
    open fun getSupportFragmentManager(): FragmentManager = FragmentManager()
}

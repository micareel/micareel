@file:Suppress("unused", "UNUSED_PARAMETER")

package android.content

import android.net.Uri

open class Intent(val action: String?, val data: Uri?) {
    constructor() : this(null as String?, null as Uri?)
    constructor(packageContext: Context?, cls: Class<*>?) : this(null as String?, null as Uri?)
    fun addFlags(flags: Int): Intent = this
    fun putExtra(name: String, value: String?): Intent = this
    fun putExtra(name: String, value: Int): Intent = this
    fun putExtra(name: String, value: Boolean): Intent = this
    companion object {
        const val ACTION_VIEW = "android.intent.action.VIEW"
        const val FLAG_ACTIVITY_NEW_TASK = 0x10000000
    }
}

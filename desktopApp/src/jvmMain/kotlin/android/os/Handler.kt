@file:Suppress("unused", "UNUSED_PARAMETER")

package android.os

open class Looper {
    companion object {
        @JvmStatic fun getMainLooper(): Looper = Looper()
        @JvmStatic fun myLooper(): Looper? = getMainLooper()
    }
}

open class Handler(val looper: Looper = Looper.getMainLooper()) {
    constructor() : this(Looper.getMainLooper())
    fun post(r: Runnable): Boolean {
        r.run()
        return true
    }
    fun postDelayed(r: Runnable, delayMillis: Long): Boolean = post(r)
}

@file:Suppress("unused", "UNUSED_PARAMETER")

package android.util

object Log {
    @JvmStatic fun d(tag: String?, msg: String?): Int { println("D/$tag: $msg"); return 0 }
    @JvmStatic fun i(tag: String?, msg: String?): Int { println("I/$tag: $msg"); return 0 }
    @JvmStatic fun w(tag: String?, msg: String?): Int { println("W/$tag: $msg"); return 0 }
    @JvmStatic fun w(tag: String?, msg: String?, tr: Throwable?): Int { println("W/$tag: $msg"); tr?.printStackTrace(); return 0 }
    @JvmStatic fun e(tag: String?, msg: String?): Int { System.err.println("E/$tag: $msg"); return 0 }
    @JvmStatic fun e(tag: String?, msg: String?, tr: Throwable?): Int { System.err.println("E/$tag: $msg"); tr?.printStackTrace(); return 0 }
    @JvmStatic fun v(tag: String?, msg: String?): Int = 0
}

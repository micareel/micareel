@file:Suppress("unused", "UNUSED_PARAMETER")

package android.content.res

import java.io.ByteArrayInputStream
import java.io.InputStream

open class Resources {
    open fun getString(id: Int): String = ""
    open fun getIdentifier(name: String, defType: String?, defPackage: String?): Int = 0
}

open class AssetManager {
    open fun open(fileName: String): InputStream = ByteArrayInputStream(ByteArray(0))
}

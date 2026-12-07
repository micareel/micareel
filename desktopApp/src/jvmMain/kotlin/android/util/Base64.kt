@file:Suppress("unused", "UNUSED_PARAMETER")

package android.util

import java.util.Base64 as JBase64

object Base64 {
    const val DEFAULT = 0
    const val NO_PADDING = 1
    const val NO_WRAP = 2
    const val CRLF = 4
    const val URL_SAFE = 8
    const val NO_CLOSE = 16

    @JvmStatic
    fun decode(str: String, flags: Int): ByteArray {
        val cleaned = str.replace("\\s".toRegex(), "")
        return if ((flags and URL_SAFE) != 0) {
            JBase64.getUrlDecoder().decode(cleaned)
        } else {
            JBase64.getDecoder().decode(cleaned)
        }
    }

    @JvmStatic
    fun decode(input: ByteArray, flags: Int): ByteArray =
        decode(String(input, Charsets.ISO_8859_1), flags)

    @JvmStatic
    fun decode(input: ByteArray, offset: Int, len: Int, flags: Int): ByteArray =
        decode(input.copyOfRange(offset, offset + len), flags)

    @JvmStatic
    fun encode(input: ByteArray, flags: Int): ByteArray {
        var encoder = if ((flags and URL_SAFE) != 0) JBase64.getUrlEncoder() else JBase64.getEncoder()
        if ((flags and NO_PADDING) != 0) {
            encoder = encoder.withoutPadding()
        }
        return encoder.encode(input)
    }

    @JvmStatic
    fun encode(input: ByteArray, offset: Int, len: Int, flags: Int): ByteArray =
        encode(input.copyOfRange(offset, offset + len), flags)

    @JvmStatic
    fun encodeToString(input: ByteArray, flags: Int): String =
        String(encode(input, flags), Charsets.ISO_8859_1)

    @JvmStatic
    fun encodeToString(input: ByteArray, offset: Int, len: Int, flags: Int): String =
        encodeToString(input.copyOfRange(offset, offset + len), flags)
}

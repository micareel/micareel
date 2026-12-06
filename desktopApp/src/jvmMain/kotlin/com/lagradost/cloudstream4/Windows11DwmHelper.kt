package com.lagradost.cloudstream4

import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Window

private interface DwmApi : StdCallLibrary {
    fun DwmSetWindowAttribute(
        hwnd: HWND,
        dwAttribute: Int,
        pvAttribute: IntByReference,
        cbAttribute: Int,
    ): Int

    companion object {
        val INSTANCE: DwmApi by lazy {
            Native.load("dwmapi", DwmApi::class.java)
        }
    }
}

private const val DWMWA_TRANSITIONS_FORCEDISABLED = 3
private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
private const val DWMWA_WINDOW_CORNER_PREFERENCE = 33
private const val DWMWA_BORDER_COLOR = 34
private const val DWMWA_SYSTEMBACKDROP_TYPE = 38
private const val DWMWCP_DONOTROUND = 1
private const val DWMWCP_ROUND = 2
private const val DWMWA_COLOR_NONE = -2 // 0xFFFFFFFE
private const val DWMSBT_MAINWINDOW = 2

/**
 * Enables native Windows 11 DWM rounded corners, drop shadow, and
 * native minimize/maximize/restore/close animations on an undecorated ComposeWindow.
 */
fun enableWindows11DwmAnimations(window: Window) {
    if (!System.getProperty("os.name", "").contains("Windows", ignoreCase = true)) return
    runCatching {
        val pointer = Native.getComponentPointer(window) ?: return
        val hwnd = HWND(pointer)

        // Ensure Windows 11 DWM treats the window as minimizable/animatable without adding a 1px non-client top bar
        val currentStyle = User32.INSTANCE.GetWindowLong(hwnd, WinUser.GWL_STYLE)
        val desiredFlags = WinUser.WS_MINIMIZEBOX or WinUser.WS_MAXIMIZEBOX or WinUser.WS_SYSMENU
        if ((currentStyle and desiredFlags) != desiredFlags) {
            User32.INSTANCE.SetWindowLong(hwnd, WinUser.GWL_STYLE, currentStyle or desiredFlags)
        }

        // Explicitly allow native DWM open/close/minimize/maximize transitions
        DwmApi.INSTANCE.DwmSetWindowAttribute(
            hwnd,
            DWMWA_TRANSITIONS_FORCEDISABLED,
            IntByReference(0),
            4,
        )

        // Windows 11 rounded corners + native dark border
        DwmApi.INSTANCE.DwmSetWindowAttribute(
            hwnd,
            DWMWA_WINDOW_CORNER_PREFERENCE,
            IntByReference(DWMWCP_ROUND),
            4,
        )
        // Subtle Windows 11 border tint (COLORREF: 0x00BBGGRR -> #3A3F4B)
        DwmApi.INSTANCE.DwmSetWindowAttribute(
            hwnd,
            DWMWA_BORDER_COLOR,
            IntByReference(0x004B3F3A),
            4,
        )
        DwmApi.INSTANCE.DwmSetWindowAttribute(
            hwnd,
            DWMWA_USE_IMMERSIVE_DARK_MODE,
            IntByReference(1),
            4,
        )
        // Windows 11 22H2+ Mica backdrop hint (safely ignored on older builds)
        DwmApi.INSTANCE.DwmSetWindowAttribute(
            hwnd,
            DWMWA_SYSTEMBACKDROP_TYPE,
            IntByReference(DWMSBT_MAINWINDOW),
            4,
        )
    }
}

fun setWindows11FullscreenBorder(window: Window, isFullscreen: Boolean) {
    if (!System.getProperty("os.name", "").contains("Windows", ignoreCase = true)) return
    runCatching {
        val pointer = Native.getComponentPointer(window) ?: return
        val hwnd = HWND(pointer)
        DwmApi.INSTANCE.DwmSetWindowAttribute(
            hwnd,
            DWMWA_WINDOW_CORNER_PREFERENCE,
            IntByReference(if (isFullscreen) DWMWCP_DONOTROUND else DWMWCP_ROUND),
            4,
        )
        DwmApi.INSTANCE.DwmSetWindowAttribute(
            hwnd,
            DWMWA_BORDER_COLOR,
            IntByReference(if (isFullscreen) DWMWA_COLOR_NONE else 0x004B3F3A),
            4,
        )
    }
}

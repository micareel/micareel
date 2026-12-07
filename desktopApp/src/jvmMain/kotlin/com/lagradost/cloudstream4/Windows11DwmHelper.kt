package com.lagradost.cloudstream4

import com.sun.jna.Callback
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.LRESULT
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.Window
import java.util.Collections
import java.util.WeakHashMap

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

private interface WinUserExt : StdCallLibrary {
    fun SetWindowLongPtrW(hWnd: HWND, nIndex: Int, dwNewLong: Callback): Pointer?
    fun CallWindowProcW(lpPrevWndFunc: Pointer, hWnd: HWND, msg: Int, wParam: WPARAM, lParam: LPARAM): LRESULT
    fun IsZoomed(hWnd: HWND): Boolean
    fun GetSystemMetrics(nIndex: Int): Int

    companion object {
        val INSTANCE: WinUserExt by lazy {
            Native.load("user32", WinUserExt::class.java, W32APIOptions.DEFAULT_OPTIONS)
        }
    }
}

private interface WndProcCallback : Callback {
    fun callback(hWnd: HWND, uMsg: Int, wParam: WPARAM, lParam: LPARAM): LRESULT
}

private const val GWLP_WNDPROC = -4
private const val WM_NCCALCSIZE = 0x0083
private const val SM_CXFRAME = 32
private const val SM_CYFRAME = 33
private const val SM_CXPADDEDBORDER = 92

private const val WS_CAPTION = 0x00C00000
private const val WS_THICKFRAME = 0x00040000

private const val SWP_NOSIZE = 0x0001
private const val SWP_NOMOVE = 0x0002
private const val SWP_NOZORDER = 0x0004
private const val SWP_NOACTIVATE = 0x0010
private const val SWP_FRAMECHANGED = 0x0020

private const val DWMWA_TRANSITIONS_FORCEDISABLED = 3
private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
private const val DWMWA_WINDOW_CORNER_PREFERENCE = 33
private const val DWMWA_BORDER_COLOR = 34
private const val DWMWA_SYSTEMBACKDROP_TYPE = 38
private const val DWMWCP_DONOTROUND = 1
private const val DWMWCP_ROUND = 2
private const val DWMWA_COLOR_NONE = -2 // 0xFFFFFFFE
private const val DWMSBT_MAINWINDOW = 2

// Keep strong references so GC never collects active WndProc callbacks
private val activeWndProcs = Collections.synchronizedMap(WeakHashMap<Window, WndProcCallback>())

/**
 * Enables native Windows 11 DWM rounded corners, drop shadow, taskbar-aware maximize,
 * and native minimize/maximize/restore/snap animations on an undecorated ComposeWindow.
 */
fun enableWindows11DwmAnimations(window: Window) {
    if (!System.getProperty("os.name", "").contains("Windows", ignoreCase = true)) return
    runCatching {
        // Ensure AWT Frame.MAXIMIZED_BOTH respects Windows taskbar work area
        (window as? Frame)?.let { frame ->
            frame.maximizedBounds = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        }

        val pointer = Native.getComponentPointer(window) ?: return
        val hwnd = HWND(pointer)

        // Subclass WndProc once to handle WM_NCCALCSIZE so we can enable WS_CAPTION | WS_THICKFRAME
        // (required for Windows 11 DWM animations, Snap, and taskbar-aware maximize) without showing an OS titlebar.
        if (!activeWndProcs.containsKey(window)) {
            var origProc: Pointer? = null
            val proc = object : WndProcCallback {
                override fun callback(hWnd: HWND, uMsg: Int, wParam: WPARAM, lParam: LPARAM): LRESULT {
                    if (uMsg == WM_NCCALCSIZE && wParam.toLong() != 0L) {
                        if (WinUserExt.INSTANCE.IsZoomed(hWnd)) {
                            val rectPtr = Pointer(lParam.toLong())
                            val pad = WinUserExt.INSTANCE.GetSystemMetrics(SM_CXPADDEDBORDER)
                            val fx = WinUserExt.INSTANCE.GetSystemMetrics(SM_CXFRAME) + pad
                            val fy = WinUserExt.INSTANCE.GetSystemMetrics(SM_CYFRAME) + pad
                            val left = rectPtr.getInt(0) + fx
                            val top = rectPtr.getInt(4) + fy
                            val right = rectPtr.getInt(8) - fx
                            val bottom = rectPtr.getInt(12) - fy
                            rectPtr.setInt(0, left)
                            rectPtr.setInt(4, top)
                            rectPtr.setInt(8, right)
                            rectPtr.setInt(12, bottom)
                        }
                        return LRESULT(0)
                    }
                    val prev = origProc ?: return LRESULT(0)
                    return WinUserExt.INSTANCE.CallWindowProcW(prev, hWnd, uMsg, wParam, lParam)
                }
            }
            origProc = WinUserExt.INSTANCE.SetWindowLongPtrW(hwnd, GWLP_WNDPROC, proc)
            if (origProc != null) {
                activeWndProcs[window] = proc
            }
        }

        val currentStyle = User32.INSTANCE.GetWindowLong(hwnd, WinUser.GWL_STYLE)
        val desiredFlags = WS_CAPTION or WS_THICKFRAME or WinUser.WS_MINIMIZEBOX or WinUser.WS_MAXIMIZEBOX or WinUser.WS_SYSMENU
        if ((currentStyle and desiredFlags) != desiredFlags) {
            User32.INSTANCE.SetWindowLong(hwnd, WinUser.GWL_STYLE, currentStyle or desiredFlags)
            User32.INSTANCE.SetWindowPos(
                hwnd,
                null,
                0,
                0,
                0,
                0,
                SWP_FRAMECHANGED or SWP_NOMOVE or SWP_NOSIZE or SWP_NOZORDER or SWP_NOACTIVATE,
            )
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

fun setWindows11FullscreenBorder(window: Window, isFullscreenOrMaximized: Boolean) {
    if (!System.getProperty("os.name", "").contains("Windows", ignoreCase = true)) return
    runCatching {
        val pointer = Native.getComponentPointer(window) ?: return
        val hwnd = HWND(pointer)
        DwmApi.INSTANCE.DwmSetWindowAttribute(
            hwnd,
            DWMWA_WINDOW_CORNER_PREFERENCE,
            IntByReference(if (isFullscreenOrMaximized) DWMWCP_DONOTROUND else DWMWCP_ROUND),
            4,
        )
        DwmApi.INSTANCE.DwmSetWindowAttribute(
            hwnd,
            DWMWA_BORDER_COLOR,
            IntByReference(if (isFullscreenOrMaximized) DWMWA_COLOR_NONE else 0x004B3F3A),
            4,
        )
    }
}

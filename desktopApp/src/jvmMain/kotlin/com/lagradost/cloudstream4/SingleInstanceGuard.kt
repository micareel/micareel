package com.lagradost.cloudstream4

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Ensures only a single MicaReel desktop window runs at once and forwards
 * activation / `cloudstreamrepo://` deep links to the already-running instance.
 */
object SingleInstanceGuard {
    private const val PORT = 47831

    @Volatile
    private var serverSocket: ServerSocket? = null

    fun tryAcquireOrForward(arg: String?): Boolean {
        val bindResult = runCatching {
            ServerSocket(PORT, 8, InetAddress.getByName("127.0.0.1"))
        }
        if (bindResult.isSuccess) {
            serverSocket = bindResult.getOrNull()
            return true
        }

        // Another instance is already listening; forward activation/arg and exit.
        runCatching {
            Socket(InetAddress.getByName("127.0.0.1"), PORT).use { socket ->
                socket.soTimeout = 1500
                PrintWriter(socket.getOutputStream(), true).println(arg?.takeIf { it.isNotBlank() } ?: "SHOW")
            }
        }
        return false
    }

    suspend fun listenForMessages(onMessage: (String) -> Unit) = withContext(Dispatchers.IO) {
        val server = serverSocket ?: return@withContext
        while (isActive && !server.isClosed) {
            val client = runCatching { server.accept() }.getOrNull() ?: continue
            runCatching {
                client.use { sock ->
                    val line = BufferedReader(InputStreamReader(sock.getInputStream())).readLine()?.trim()
                    if (!line.isNullOrBlank()) {
                        withContext(Dispatchers.Main) {
                            onMessage(line)
                        }
                    }
                }
            }
        }
    }

    fun release() {
        runCatching { serverSocket?.close() }
        serverSocket = null
    }
}

package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.utils.ExtractorLink
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Lightweight local HTTP proxy for Windows media players (such as libvlc / VLC).
 * Forwards `Range` requests, custom `headers`, `Referer`, modern TLS, and rewrites
 * HLS `.m3u8` playlists so protected streams and segments work reliably.
 */
object LocalStreamProxy {
    @Volatile
    private var client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val proxyExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "MicaReel-ProxyConn").apply { isDaemon = true }
    }

    fun updateClient(newClient: OkHttpClient) {
        client = newClient.newBuilder()
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var currentLink: ExtractorLink? = null

    @Synchronized
    fun registerStream(link: ExtractorLink): String {
        currentLink = link
        val socket = serverSocket ?: ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).also { server ->
            serverSocket = server
            thread(isDaemon = true, name = "CloudStream-LocalProxy") {
                acceptLoop(server)
            }
        }
        val encoded = URLEncoder.encode(link.url, Charsets.UTF_8)
        return "http://127.0.0.1:${socket.localPort}/proxy?url=$encoded"
    }

    private fun acceptLoop(server: ServerSocket) {
        while (!server.isClosed) {
            val clientSocket = runCatching { server.accept() }.getOrNull() ?: continue
            proxyExecutor.execute {
                handleConnection(clientSocket, server.localPort)
            }
        }
    }

    private fun handleConnection(socket: Socket, localPort: Int) {
        socket.use { sock ->
            runCatching {
                sock.tcpNoDelay = true
                sock.soTimeout = 30_000
            }
            val link = currentLink ?: return
            val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            val method = parts.firstOrNull()?.uppercase() ?: "GET"
            val path = parts.getOrNull(1) ?: "/proxy"

            val targetUrl = extractQueryUrl(path) ?: link.url

            var rangeHeader: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(":").trim()
                }
            }

            val reqBuilder = Request.Builder().url(targetUrl)
            if (method == "HEAD") reqBuilder.head() else reqBuilder.get()

            var hasUserAgent = false
            link.headers.forEach { (k, v) ->
                if (k.equals("user-agent", ignoreCase = true)) hasUserAgent = true
                reqBuilder.header(k, v)
            }
            if (!hasUserAgent) {
                reqBuilder.header("User-Agent", USER_AGENT)
            }
            if (link.referer.isNotBlank()) {
                reqBuilder.header("Referer", link.referer)
            }
            if (!rangeHeader.isNullOrBlank()) {
                reqBuilder.header("Range", rangeHeader)
            }

            runCatching {
                client.newCall(reqBuilder.build()).execute().use { upstream ->
                    val out = sock.getOutputStream()
                    val contentType = upstream.header("Content-Type")
                    val isPlaylist = isM3u8Response(targetUrl, contentType)

                    if (isPlaylist && method != "HEAD") {
                        val rawText = upstream.body.string()
                        val finalUrl = upstream.request.url.toString()
                        val rewritten = rewriteM3u8(rawText, finalUrl, localPort)
                        val bytes = rewritten.toByteArray(Charsets.UTF_8)

                        val headers = buildString {
                            append("HTTP/1.1 ${upstream.code} ${upstream.message.ifBlank { "OK" }}\r\n")
                            append("Content-Type: application/vnd.apple.mpegurl\r\n")
                            append("Content-Length: ${bytes.size}\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        out.write(headers.toByteArray(Charsets.ISO_8859_1))
                        out.write(bytes)
                        out.flush()
                        return
                    }

                    val statusLine = "HTTP/1.1 ${upstream.code} ${upstream.message.ifBlank { "OK" }}\r\n"
                    val headersBuilder = StringBuilder(statusLine)
                    contentType?.let { headersBuilder.append("Content-Type: $it\r\n") }
                    upstream.header("Content-Length")?.let { headersBuilder.append("Content-Length: $it\r\n") }
                    upstream.header("Content-Range")?.let { headersBuilder.append("Content-Range: $it\r\n") }
                    headersBuilder.append("Accept-Ranges: ${upstream.header("Accept-Ranges") ?: "bytes"}\r\n")
                    headersBuilder.append("Connection: close\r\n\r\n")

                    out.write(headersBuilder.toString().toByteArray(Charsets.ISO_8859_1))
                    if (method != "HEAD") {
                        upstream.body.byteStream().use { bodyStream ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val read = bodyStream.read(buffer)
                                if (read == -1) break
                                out.write(buffer, 0, read)
                            }
                        }
                    }
                    out.flush()
                }
            }
        }
    }

    private fun extractQueryUrl(path: String): String? {
        val query = path.substringAfter("?", "")
        if (query.isEmpty()) return null
        val param = query.split("&").firstOrNull { it.startsWith("url=") } ?: return null
        return runCatching { URLDecoder.decode(param.removePrefix("url="), Charsets.UTF_8) }.getOrNull()
    }

    private fun isM3u8Response(url: String, contentType: String?): Boolean {
        val lowerUrl = url.substringBefore("?").lowercase()
        val lowerType = contentType?.lowercase().orEmpty()
        return lowerUrl.endsWith(".m3u8") ||
            lowerType.contains("mpegurl") ||
            lowerType.contains("x-mpegurl")
    }

    private fun rewriteM3u8(playlist: String, baseUrl: String, localPort: Int): String {
        val baseUri = runCatching { URI(baseUrl) }.getOrNull()
        val uriAttrRegex = Regex("""URI="([^"]+)"""")

        return playlist.lineSequence().joinToString("\n") { line ->
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> line
                trimmed.startsWith("#") -> {
                    uriAttrRegex.replace(line) { match ->
                        val resolved = resolveUri(baseUri, match.groupValues[1])
                        """URI="${toProxyUrl(resolved, localPort)}""""
                    }
                }
                else -> {
                    val resolved = resolveUri(baseUri, trimmed)
                    toProxyUrl(resolved, localPort)
                }
            }
        }
    }

    private fun resolveUri(baseUri: URI?, raw: String): String {
        if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
        return runCatching { baseUri?.resolve(raw)?.toString() }.getOrNull() ?: raw
    }

    private fun toProxyUrl(targetUrl: String, localPort: Int): String {
        val encoded = URLEncoder.encode(targetUrl, Charsets.UTF_8)
        return "http://127.0.0.1:$localPort/proxy?url=$encoded"
    }
}

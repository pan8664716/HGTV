// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player

import com.hgtv.star.core.RemoteVideo
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.Executors

/**
 * 给无法直接接入 [RemoteVideoStreamProvider] 的内核（MPV 与 API < 23 的系统内核）使用的本地回环 HTTP 服务。
 *
 * 底层复用 [RemoteVideoStreamProvider] 的 `512KB` 内存分块缓存，跨 Range 连接与
 * Seek/探测请求直接命中内存，不再每次 Socket 都穿透到 `RemoteVideo.read`。
 *
 * 只监听回环地址、只服务一个固定路径；`close()` 会同时关掉监听、局部缓存与所有在途连接。
 */
internal class SystemStreamProxy(private val video: RemoteVideo) : Closeable {
    private val provider = RemoteVideoStreamProvider(video)
    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "hgtv-system-proxy").apply { isDaemon = true }
    }
    private val sockets = Collections.synchronizedSet(mutableSetOf<Socket>())
    @Volatile private var closed = false
    @Volatile var lastFailure: Throwable? = null
        private set

    val url = "http://127.0.0.1:${server.localPort}/stream.mp4"

    private val acceptThread = Thread({ acceptLoop() }, "hgtv-system-proxy-accept").apply {
        isDaemon = true
        start()
    }

    private fun acceptLoop() {
        while (!closed) {
            val socket = try {
                server.accept()
            } catch (_: IOException) {
                break
            }
            sockets += socket
            runCatching {
                executor.execute {
                    runCatching { serve(socket) }
                    sockets -= socket
                    runCatching { socket.close() }
                }
            }.onFailure {
                sockets -= socket
                runCatching { socket.close() }
            }
        }
    }

    private fun serve(socket: Socket) {
        val input = BufferedInputStream(socket.getInputStream())
        val output = BufferedOutputStream(socket.getOutputStream())
        val requestLine = readLine(input) ?: return
        if (requestLine.isEmpty()) return
        var rangeHeader: String? = null
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Range:", true)) {
                rangeHeader = line.substringAfter(':').trim()
            }
        }
        val method = requestLine.substringBefore(' ')
        val total = provider.length()
        if (total <= 0L) {
            writeStatus(output, 503, "Service Unavailable")
            return
        }
        val range = parseRange(rangeHeader, total)
        val start = range?.first ?: 0L
        val end = range?.last ?: (total - 1)
        if (start > end || start >= total) {
            writeStatus(output, 416, "Range Not Satisfiable")
            return
        }
        val length = end - start + 1
        val header = buildString {
            append(if (range == null) "HTTP/1.1 200 OK\r\n" else "HTTP/1.1 206 Partial Content\r\n")
            append("Content-Type: video/mp4\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: ").append(length).append("\r\n")
            if (range != null) {
                append("Content-Range: bytes ")
                    .append(start).append('-').append(end).append('/').append(total).append("\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.US_ASCII))
        output.flush()
        if (method.equals("HEAD", true)) return
        val buffer = ByteArray(64 * 1024)
        var position = start
        while (position <= end && !closed) {
            val want = minOf(buffer.size.toLong(), end - position + 1).toInt()
            val read = try {
                provider.read(position, buffer, 0, want)
            } catch (problem: IOException) {
                lastFailure = problem
                break
            }
            if (read <= 0) break
            output.write(buffer, 0, read)
            output.flush()
            position += read
        }
    }

    private fun parseRange(header: String?, total: Long): LongRange? {
        if (header == null) return null
        val value = header.substringAfter("bytes=", "").trim()
        if (value.isEmpty() || value.contains(',')) return null
        val dash = value.indexOf('-')
        if (dash < 0) return null
        val first = value.substring(0, dash).trim()
        val second = value.substring(dash + 1).trim()
        if (first.isEmpty()) {
            val suffix = second.toLongOrNull() ?: return null
            if (suffix <= 0L) return null
            val start = (total - suffix).coerceAtLeast(0L)
            return start..(total - 1)
        }
        val start = first.toLongOrNull() ?: return null
        val end = if (second.isEmpty()) total - 1 else second.toLongOrNull() ?: return null
        if (start < 0L || end < start) return null
        return start.coerceAtMost(total - 1)..end.coerceAtMost(total - 1)
    }

    private fun writeStatus(output: BufferedOutputStream, code: Int, text: String) {
        val body = "$code $text".toByteArray(Charsets.US_ASCII)
        output.write(
            ("HTTP/1.1 $code $text\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n")
                .toByteArray(Charsets.US_ASCII),
        )
        output.write(body)
        output.flush()
    }

    private fun readLine(input: InputStream): String? {
        val bytes = StringBuilder()
        while (bytes.length < 8192) {
            val next = input.read()
            if (next < 0) return if (bytes.isEmpty()) null else bytes.toString()
            if (next == '\n'.code) return bytes.toString().trimEnd('\r')
            bytes.append(next.toChar())
        }
        return bytes.toString()
    }

    override fun close() {
        if (closed) return
        closed = true
        provider.close()
        runCatching { server.close() }
        val active = synchronized(sockets) { sockets.toList() }
        active.forEach { runCatching { it.close() } }
        synchronized(sockets) { sockets.clear() }
        executor.shutdownNow()
        acceptThread.interrupt()
    }
}

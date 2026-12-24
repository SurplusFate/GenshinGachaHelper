package com.genshin.gachahelper.auth

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * 极验验证页诊断服务器（2026-12 诊断专用）。
 *
 * 目的不是"跑通验证"，而是**搞清楚到底断在哪一步**。
 * 前五轮修复都建立在"Permissions policy violation 是致命错误"这个假设上，
 * 但从未验证过——用户指出官方同样跑在浏览器里却一切正常，说明那个假设很可能错。
 *
 * 本页在极验每个关键节点写入 console，配合 App 的 onConsoleMessage 落进日志：
 *   [DIAG] page-loaded        页面开始执行
 *   [DIAG] gt-js-loaded       loader 脚本就绪
 *   [DIAG] init-called        调用 initGeetest 之前
 *   [DIAG] init-returned      initGeetest 立即返回（不等于回调）
 *   [DIAG] callback-entered   initGeetest 回调真正执行 ← 关键分水岭
 *   [DIAG] append-done        组件挂载完成
 *   [DIAG] error              JS 全局异常
 * 哪一行为最后一行的，就是断点位置。
 */
class CaptchaDiagnosticServer {

    @Volatile
    private var socket: ServerSocket? = null

    @Volatile
    var port: Int = 0
        private set

    fun start(pageHtml: String): String? = try {
        val server = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))
        socket = server
        port = server.localPort
        thread(isDaemon = true, name = "captcha-diag") { loop(server, pageHtml) }
        AppLog.i("CaptchaDiag", "start", "http://127.0.0.1:$port/captcha")
        "http://127.0.0.1:$port/captcha"
    } catch (e: Exception) {
        AppLog.e("CaptchaDiag", "start", "失败 ${e.javaClass.simpleName}: ${e.message}", e)
        null
    }

    private fun loop(server: ServerSocket, html: String) {
        while (!server.isClosed) {
            val c = try { server.accept() } catch (_: Exception) { break }
            runCatching { handle(c, html) }
            runCatching { c.close() }
        }
    }

    private fun handle(client: Socket, html: String) {
        val reader = BufferedReader(InputStreamReader(client.getInputStream()))
        val first = reader.readLine() ?: return
        while (true) { if ((reader.readLine() ?: break).isEmpty()) break }

        val path = first.split(" ").getOrNull(1)?.substringBefore('?') ?: "/"
        val (status, ct, body) = when {
            path == "/captcha" -> Triple("200 OK", "text/html; charset=utf-8",
                html.toByteArray(Charsets.UTF_8))
            path.startsWith("/proxy/static.geetest.com/") -> {
                val up = "https://static.geetest.com/" + path.removePrefix("/proxy/static.geetest.com/")
                val b = fetch(up)
                if (b != null) Triple("200 OK", contentType(path), b)
                else Triple("502 Bad Gateway", "text/plain", "upstream fail".toByteArray())
            }
            path.startsWith("/proxy/static.geevisit.com/") -> {
                val up = "https://static.geevisit.com/" + path.removePrefix("/proxy/static.geevisit.com/")
                val b = fetch(up)
                if (b != null) Triple("200 OK", contentType(path), b)
                else Triple("502 Bad Gateway", "text/plain", "upstream fail".toByteArray())
            }
            path == "/favicon.ico" -> Triple("204 No Content", "image/x-icon", ByteArray(0))
            else -> Triple("404 Not Found", "text/plain", "nf".toByteArray())
        }

        val out: OutputStream = client.getOutputStream()
        out.write(buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            append("Content-Type: ").append(ct).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            // 关键：用**响应头**放行 unload。
            // meta http-equiv 对同页文档无效，只有 HTTP 头才生效。
            append("Permissions-Policy: unload=*\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.US_ASCII))
        if (body.isNotEmpty()) out.write(body)
        out.flush()
    }

    private fun contentType(path: String) = when {
        path.endsWith(".js") -> "application/javascript; charset=utf-8"
        path.endsWith(".css") -> "text/css"
        path.endsWith(".png") -> "image/png"
        path.endsWith(".jpg") || path.endsWith(".jpeg") -> "image/jpeg"
        path.endsWith(".gif") -> "image/gif"
        path.endsWith(".svg") -> "image/svg+xml"
        else -> "application/octet-stream"
    }

    private fun fetch(url: String): ByteArray? = try {
        val req = okhttp3.Request.Builder().url(url)
            .addHeader("Referer", "https://webstatic.mihoyo.com/")
            .addHeader("User-Agent",
                "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/108.0.5359.128 Mobile Safari/537.36")
            .build()
        okhttp3.OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build()
            .newCall(req).execute().use { it.body?.bytes() }
    } catch (_: Exception) { null }

    fun stop() { runCatching { socket?.close() }; socket = null }
}

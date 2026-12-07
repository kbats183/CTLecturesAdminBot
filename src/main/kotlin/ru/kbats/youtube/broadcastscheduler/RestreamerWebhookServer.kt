package ru.kbats.youtube.broadcastscheduler

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.net.InetSocketAddress
import java.util.concurrent.Executors

@Serializable
internal data class QualityEvent(val stream: String, val problem: String, val status: String)

internal class RestreamerWebhookServer(
    port: Int,
    private val chatFor: suspend (String) -> Long?,
    private val deliver: (Long, String) -> Boolean
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(javaClass)
    private val server = HttpServer.create(InetSocketAddress(port), 32)
    private val workers = Executors.newFixedThreadPool(4)
    val port: Int get() = server.address.port

    fun start() {
        server.executor = workers
        server.createContext("/hooks/restreamer/") { exchange ->
            exchange.use {
                val code = try {
                    handle(it)
                } catch (_: Exception) {
                    logger.warn("Restreamer webhook delivery failed")
                    503
                }
                it.sendResponseHeaders(code, -1)
            }
        }
        server.start()
    }

    private fun handle(exchange: HttpExchange): Int {
        if (exchange.requestMethod != "POST") {
            exchange.responseHeaders.set("Allow", "POST")
            return 405
        }
        val token = path.matchEntire(exchange.requestURI.rawPath)?.groupValues?.get(1) ?: return 404
        val chat = runBlocking {
            chatFor(token)
        } ?: return 404
        val body = exchange.requestBody.readNBytes(8193)
        if (body.size > 8192) return 413
        val event = try {
            Json.decodeFromString<QualityEvent>(body.decodeToString())
        } catch (_: SerializationException) {
            return 400
        }
        if (event.stream.isBlank() || event.stream.length > 512 || event.stream.any(Char::isISOControl)) return 400
        val problem = problems[event.problem] ?: return 400
        val status = when (event.status) {
            "firing" -> "Обнаружена проблема"
            "resolved" -> "Алерт снят"
            else -> return 400
        }
        return if (deliver(chat, "${event.stream} — $status: $problem")) 204 else 502
    }

    override fun close() {
        server.stop(0)
        workers.shutdownNow()
    }

    private companion object {
        val path = Regex("/hooks/restreamer/([A-Za-z0-9_-]{43})")
        val problems = mapOf(
            "audio_silence" to "тишина",
            "audio_white_noise" to "белый шум",
            "video_black_screen" to "чёрный экран",
            "video_frozen" to "зависшая картинка"
        )
    }
}

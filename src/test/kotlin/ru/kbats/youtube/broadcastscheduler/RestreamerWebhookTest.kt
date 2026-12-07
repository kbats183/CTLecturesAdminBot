package ru.kbats.youtube.broadcastscheduler

import com.github.kotlintelegrambot.bot
import com.mongodb.kotlin.client.coroutine.MongoClient
import com.sun.net.httpserver.HttpServer
import de.bwaldvogel.mongo.MongoServer
import de.bwaldvogel.mongo.backend.memory.MemoryBackend
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.LinkedBlockingQueue

class RestreamerWebhookTest {
    @Test
    fun `links are stable across repository instances and identify distinct chats`() {
        val mongo = MongoServer(MemoryBackend())
        try {
            MongoClient.create(mongo.bindAndGetConnectionString()).use { client ->
                val db = client.getDatabase("test")
                runBlocking {
                    val recipients = WebhookRecipients(db)
                    recipients.ensureIndex()
                    val token = recipients.tokenFor(42)
                    val otherToken = recipients.tokenFor(73)
                    assertTrue(token.matches(Regex("[A-Za-z0-9_-]{43}")))
                    assertTrue(otherToken != token)
                    val reopened = WebhookRecipients(db)
                    assertEquals(token, reopened.tokenFor(42))
                    assertEquals(42L, reopened.chatFor(token))
                    assertEquals(73L, reopened.chatFor(otherToken))
                    assertEquals(null, reopened.chatFor("unknown"))
                }
            }
        } finally {
            mongo.shutdownNow()
        }
    }

    @Test
    fun `webhook routes events to the private chat attached to the token`() {
        val token = "A".repeat(43)
        val requests = LinkedBlockingQueue<Pair<String,String>>()
        val telegram = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        telegram.createContext("/") { exchange ->
            exchange.use {
                val body = it.requestBody.readBytes().decodeToString()
                requests.add(it.requestURI.path to URLDecoder.decode(body, Charsets.UTF_8))
                val reply = """{"ok":true,"result":{"message_id":1,"date":1,"chat":{"id":42,"type":"private"}}}""".toByteArray()
                it.responseHeaders.set("Content-Type","application/json")
                it.sendResponseHeaders(200, reply.size.toLong())
                it.responseBody.write(reply)
            }
        }
        telegram.start()
        try {
            val bot = bot {
                this.token = "123:local"
                apiUrl = "http://127.0.0.1:${telegram.address.port}/"
            }
            RestreamerWebhookServer(0, { if (it == token) 42L else null }, bot::sendQualityMessage).use { server ->
                server.start()
                val http = HttpClient.newHttpClient()
                fun post(key: String, data: String): Int {
                    val uri = URI.create("http://127.0.0.1:${server.port}/hooks/restreamer/$key")
                    val request = HttpRequest.newBuilder(uri).POST(HttpRequest.BodyPublishers.ofString(data)).build()
                    return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()
                }
                val event = """{"stream":"lecture","problem":"audio_silence","status":"firing"}"""
                assertEquals(404, post("B".repeat(43), event))
                assertEquals(400, post(token, event.replace("audio_silence","invalid")))
                assertTrue(requests.isEmpty())
                for ((status, description) in listOf("firing" to "Обнаружена проблема", "resolved" to "Алерт снят")) {
                    assertEquals(204, post(token, event.replace("firing", status)))
                    val (path, body) = requests.remove()
                    assertTrue(path.endsWith("/sendMessage"), path)
                    assertTrue(body.contains("42") && body.contains("lecture") && body.contains(description), body)
                }
            }
        } finally {
            telegram.stop(0)
        }
    }
}

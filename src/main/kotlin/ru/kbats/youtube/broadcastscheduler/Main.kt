package ru.kbats.youtube.broadcastscheduler

import com.github.kotlintelegrambot.Bot
import com.github.kotlintelegrambot.entities.ChatId
import kotlinx.coroutines.runBlocking
import com.github.kotlintelegrambot.bot
import com.github.kotlintelegrambot.dispatch
import com.github.kotlintelegrambot.logging.LogLevel
import ru.kbats.youtube.broadcastscheduler.bot.setupDispatcher
import ru.kbats.youtube.broadcastscheduler.platforms.restreamer.Restreamer
import ru.kbats.youtube.broadcastscheduler.platforms.vk.VKApi
import ru.kbats.youtube.broadcastscheduler.states.UserStateStorage
import ru.kbats.youtube.broadcastscheduler.platforms.youtube.YoutubeApi
import ru.kbats.youtube.broadcastscheduler.platforms.youtube.getCredentials

class Application(private val config: Config) {
    internal val youtubeApi = YoutubeApi(getCredentials(System.getenv("YT_ENV") ?: "ct_lectures")!!)
    internal val vkApi = VKApi(config.vkConfig)
    internal val repository = getRepository(config)
    internal val filesRepository = FilesRepository(config)
    internal val userStates = UserStateStorage()
    internal val restreamer = Restreamer(config.restreamerApiUrl)

    internal val webhookBaseUrl = System.getenv("WEBHOOK_PUBLIC_BASE_URL")?.trimEnd('/')?.takeIf {
        it.isNotBlank()
    }

    fun run() {
        val bot = bot {
            logLevel = LogLevel.All(networkLogLevel = LogLevel.Network.None)
            token = config.botApiToken
            dispatch {
                setupDispatcher(this)
            }
        }
        if (webhookBaseUrl != null) {
            runBlocking {
                repository.webhooks.ensureIndex()
            }
            val server = RestreamerWebhookServer(8090, repository.webhooks::chatFor, bot::sendQualityMessage)
            server.start()
            Runtime.getRuntime().addShutdownHook(Thread {
                server.close()
            })
        }
        bot.startPolling()
    }

    companion object {
        const val thumbnailsDirectory = "thumbnails"
    }
}


internal fun Bot.sendQualityMessage(chat: Long, text: String): Boolean =
    sendMessage(ChatId.fromId(chat), text).getOrNull() != null

fun main() {
//    println("${Clock.System.now().epochSeconds}")
//    println("${Clock.System.now().toLocalDateTime(timeZone)}")
    val application = Application(config())
    application.run()
}

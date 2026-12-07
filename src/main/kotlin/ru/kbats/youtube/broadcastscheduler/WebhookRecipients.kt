package ru.kbats.youtube.broadcastscheduler

import com.mongodb.client.model.Filters.eq
import com.mongodb.client.model.FindOneAndUpdateOptions
import com.mongodb.client.model.IndexOptions
import com.mongodb.client.model.Indexes
import com.mongodb.client.model.ReturnDocument
import com.mongodb.client.model.Updates.setOnInsert
import com.mongodb.kotlin.client.coroutine.MongoDatabase
import kotlinx.coroutines.flow.firstOrNull
import org.bson.Document
import java.security.SecureRandom
import java.util.Base64

class WebhookRecipients(db: MongoDatabase) {
    private val recipients = db.getCollection<Document>("restreamerWebhookRecipients")
    private val random = SecureRandom()

    suspend fun ensureIndex() {
        recipients.createIndex(Indexes.ascending("token"), IndexOptions().unique(true))
    }

    suspend fun tokenFor(chatId: Long): String {
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        val record = recipients.findOneAndUpdate(
            eq("_id", chatId), setOnInsert("token", token),
            FindOneAndUpdateOptions().upsert(true).returnDocument(ReturnDocument.AFTER)
        )
        return requireNotNull(record).getString("token")
    }

    suspend fun chatFor(token: String): Long? =
        recipients.find(eq("token", token)).firstOrNull()?.getLong("_id")
}

package com.metriowl.sdk.support

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeParseException

// Wire models of the support protocol (docs/SUPPORT_PROTOCOL.md of the MetriOwl server). Unknown values of enumerations
// are kept as they are and unknown fields are ignored, so a newer server never breaks an older SDK.

/** The kind of a conversation. */
class ConversationCategory private constructor(val rawValue: String) {
    override fun equals(other: Any?): Boolean = other is ConversationCategory && other.rawValue == rawValue
    override fun hashCode(): Int = rawValue.hashCode()
    override fun toString(): String = rawValue

    /** Whether this is one of the four kinds the SDK knows. */
    val isKnown: Boolean get() = this in allCases

    companion object {
        val Problem = ConversationCategory("problem")
        val Bug = ConversationCategory("bug")
        val Idea = ConversationCategory("idea")
        val Question = ConversationCategory("question")
        val allCases: List<ConversationCategory> = listOf(Problem, Bug, Idea, Question)

        fun of(rawValue: String): ConversationCategory = allCases.firstOrNull { it.rawValue == rawValue } ?: ConversationCategory(rawValue)
    }
}

/** The state of a conversation. */
class ConversationStatus private constructor(val rawValue: String) {
    override fun equals(other: Any?): Boolean = other is ConversationStatus && other.rawValue == rawValue
    override fun hashCode(): Int = rawValue.hashCode()
    override fun toString(): String = rawValue

    companion object {
        val Open = ConversationStatus("open")
        val WaitingForUser = ConversationStatus("waiting_for_user")
        val Resolved = ConversationStatus("resolved")

        fun of(rawValue: String): ConversationStatus = listOf(Open, WaitingForUser, Resolved).firstOrNull { it.rawValue == rawValue } ?: ConversationStatus(rawValue)
    }
}

/** Who wrote a message. */
class MessageAuthor private constructor(val rawValue: String) {
    override fun equals(other: Any?): Boolean = other is MessageAuthor && other.rawValue == rawValue
    override fun hashCode(): Int = rawValue.hashCode()
    override fun toString(): String = rawValue

    companion object {
        val User = MessageAuthor("user")
        val Team = MessageAuthor("team")
        val System = MessageAuthor("system")

        fun of(rawValue: String): MessageAuthor = listOf(User, Team, System).firstOrNull { it.rawValue == rawValue } ?: MessageAuthor(rawValue)
    }
}

/** How the user rated a resolved conversation. */
enum class ConversationRating(val wire: String) {
    Helpful("helpful"),
    NotHelpful("not_helpful");

    companion object {
        fun of(wire: String?): ConversationRating? = entries.firstOrNull { it.wire == wire }
    }
}

/** What the user did with an announcement. */
enum class AnnouncementReceiptKind(val wire: String) { Shown("shown"), Dismissed("dismissed"), Clicked("clicked") }

/** A picture on a message, already cleaned by the server. */
data class Attachment(
    val id: String,
    val contentType: String,
    val bytes: Long,
    val width: Int?,
    val height: Int?,
    /** Path relative to the server; fetch it with [SupportCenter.attachmentData]. */
    val url: String
)

/** One message of a conversation. */
data class Message(
    val id: String,
    val author: MessageAuthor,
    val body: String,
    val createdAt: Instant,
    val attachments: List<Attachment>
)

/** A conversation. The list endpoint fills [preview], the detail endpoint [messages]. */
data class Conversation(
    val id: String,
    val category: ConversationCategory,
    val subject: String?,
    val status: ConversationStatus,
    val rating: ConversationRating?,
    val createdAt: Instant,
    val lastMessageAt: Instant,
    val unread: Int,
    val preview: String?,
    val messages: List<Message>
)

/** The answer of `POST .../messages`. */
data class SentMessage(
    val id: String,
    val author: MessageAuthor,
    val body: String,
    val createdAt: Instant,
    val attachments: List<Attachment>,
    val conversationId: String,
    val conversationStatus: ConversationStatus
)

/** A conversation with unread replies, as listed in the state. */
data class ConversationPreview(
    val id: String,
    val subject: String?,
    val category: ConversationCategory,
    val status: ConversationStatus,
    val unread: Int,
    val preview: String?,
    val lastTeamMessageAt: Instant?
)

/** Switches of the team for the triggers in the SDK. */
data class SupportSettings(
    val shakeEnabled: Boolean = true,
    val screenshotEnabled: Boolean = true,
    val crashPromptEnabled: Boolean = true
)

/** The call to action button of an announcement. */
data class AnnouncementAction(val label: String, val url: String)

/** An announcement that is due. */
data class Announcement(
    val id: String,
    val language: String,
    val title: String,
    /** Markdown. */
    val body: String,
    /** Path of the image relative to the server, or null. */
    val imagePath: String?,
    val cta: AnnouncementAction?,
    val publishedAt: Instant?
)

/** The state that drives the bubble, the chat header and announcements. */
data class SupportState(
    val unread: Int = 0,
    val conversations: List<ConversationPreview> = emptyList(),
    /** `""`, `few_minutes`, `few_hours`, `one_day` or `few_days`. */
    val expectedResponse: String = "",
    val expectedResponseText: String? = null,
    val awayText: String? = null,
    val settings: SupportSettings = SupportSettings(),
    val announcements: List<Announcement> = emptyList()
)

internal data class RegistrationResponse(val installationId: String, val secret: String)
internal data class ReceiptResponse(val id: String, val kind: String, val recorded: Boolean)
internal data class ReadResponse(val id: String, val unread: Int)
internal data class RatingResponse(val id: String, val rating: ConversationRating?)

/** Reads the answers of the server. Missing optional fields get their defaults; a missing required field is an error. */
internal object SupportJson {
    fun parseDate(text: String): Instant? = try {
        Instant.parse(text)
    } catch (_: DateTimeParseException) {
        null
    }

    private fun JSONObject.str(key: String): String? = if (!has(key) || isNull(key)) null else getString(key)
    private fun JSONObject.requiredStr(key: String): String = str(key) ?: throw JSONException("Missing $key")
    private fun JSONObject.int(key: String, default: Int = 0): Int = if (!has(key) || isNull(key)) default else getInt(key)
    private fun JSONObject.date(key: String): Instant? = str(key)?.let { parseDate(it) }
    private fun JSONObject.requiredDate(key: String): Instant = date(key) ?: throw JSONException("Invalid date $key")
    private fun JSONObject.objects(key: String): List<JSONObject> {
        val array: JSONArray = optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }

    fun obj(data: ByteArray): JSONObject = JSONObject(String(data, Charsets.UTF_8))

    fun registration(json: JSONObject) = RegistrationResponse(json.requiredStr("installation_id"), json.requiredStr("secret"))

    fun attachment(json: JSONObject) = Attachment(
        id = json.requiredStr("id"),
        contentType = json.str("content_type") ?: "image/jpeg",
        bytes = if (json.isNull("bytes")) 0 else json.optLong("bytes"),
        width = if (json.isNull("width")) null else json.optInt("width"),
        height = if (json.isNull("height")) null else json.optInt("height"),
        url = json.requiredStr("url")
    )

    fun message(json: JSONObject) = Message(
        id = json.requiredStr("id"),
        author = MessageAuthor.of(json.requiredStr("author")),
        body = json.str("body") ?: "",
        createdAt = json.requiredDate("created_at"),
        attachments = json.objects("attachments").map(::attachment)
    )

    fun sentMessage(json: JSONObject) = SentMessage(
        id = json.requiredStr("id"),
        author = MessageAuthor.of(json.requiredStr("author")),
        body = json.str("body") ?: "",
        createdAt = json.requiredDate("created_at"),
        attachments = json.objects("attachments").map(::attachment),
        conversationId = json.requiredStr("conversation_id"),
        conversationStatus = ConversationStatus.of(json.requiredStr("conversation_status"))
    )

    fun conversation(json: JSONObject) = Conversation(
        id = json.requiredStr("id"),
        category = ConversationCategory.of(json.requiredStr("category")),
        subject = json.str("subject"),
        status = ConversationStatus.of(json.requiredStr("status")),
        rating = ConversationRating.of(json.str("rating")),
        createdAt = json.requiredDate("created_at"),
        lastMessageAt = json.requiredDate("last_message_at"),
        unread = json.int("unread"),
        preview = json.str("preview"),
        messages = json.objects("messages").map(::message)
    )

    fun conversationList(json: JSONObject): List<Conversation> = json.objects("conversations").map(::conversation)

    fun preview(json: JSONObject) = ConversationPreview(
        id = json.requiredStr("id"),
        subject = json.str("subject"),
        category = ConversationCategory.of(json.requiredStr("category")),
        status = ConversationStatus.of(json.requiredStr("status")),
        unread = json.int("unread"),
        preview = json.str("preview"),
        lastTeamMessageAt = json.date("last_team_message_at")
    )

    fun announcement(json: JSONObject): Announcement {
        val cta = json.optJSONObject("cta")
        return Announcement(
            id = json.requiredStr("id"),
            language = json.str("language") ?: "en",
            title = json.str("title") ?: "",
            body = json.str("body") ?: "",
            imagePath = json.str("image_path"),
            cta = cta?.let { c -> c.str("label")?.let { label -> c.str("url")?.let { url -> AnnouncementAction(label, url) } } },
            publishedAt = json.date("published_at")
        )
    }

    fun state(json: JSONObject): SupportState {
        val settings = json.optJSONObject("settings")
        return SupportState(
            unread = json.int("unread"),
            conversations = json.objects("conversations").map(::preview),
            expectedResponse = json.str("expected_response") ?: "",
            expectedResponseText = json.str("expected_response_text"),
            awayText = json.str("away_text"),
            settings = SupportSettings(
                shakeEnabled = settings?.optBoolean("shake_enabled", true) ?: true,
                screenshotEnabled = settings?.optBoolean("screenshot_enabled", true) ?: true,
                crashPromptEnabled = settings?.optBoolean("crash_prompt_enabled", true) ?: true
            ),
            announcements = json.objects("announcements").map(::announcement)
        )
    }

    fun receipt(json: JSONObject) = ReceiptResponse(json.requiredStr("id"), json.str("kind") ?: "", json.optBoolean("recorded"))

    fun read(json: JSONObject) = ReadResponse(json.requiredStr("id"), json.int("unread"))

    fun rating(json: JSONObject) = RatingResponse(json.requiredStr("id"), ConversationRating.of(json.str("rating")))
}

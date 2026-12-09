package com.metriowl.sdk.support

import android.content.Intent
import com.metriowl.sdk.MetriOwl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The three calls that connect Firebase Cloud Messaging to the SDK. The SDK has no dependency on Firebase: your app owns
 * the `FirebaseMessagingService` (and the Firebase configuration) and forwards to these functions.
 *
 * ```kotlin
 * class AppMessagingService : FirebaseMessagingService() {
 *     override fun onNewToken(token: String) = MetriOwlPush.onNewToken(token)
 *     override fun onMessageReceived(message: RemoteMessage) {
 *         if (!MetriOwlPush.onMessageReceived(message.data)) { /* your own push */ }
 *     }
 * }
 * ```
 *
 * When the user opens a notification of the team, call [conversationIdFrom] with the intent and show the chat.
 */
object MetriOwlPush {
    /** Name of the data field (and intent extra) that carries the conversation of a push. */
    const val CONVERSATION_ID_KEY = "conversation_id"

    /**
     * Called after the user allowed notifications in the system dialog of the pre-prompt. Fetch the FCM token here and
     * give it to [onNewToken]: the SDK has no dependency on Firebase.
     */
    @JvmStatic
    @Volatile
    var onPermissionGranted: (() -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Sends the new FCM token to MetriOwl. Does nothing before `MetriOwl.instance.initialize(...)`. */
    @JvmStatic
    @JvmOverloads
    fun onNewToken(token: String, announcements: Boolean? = null) {
        if (!MetriOwl.instance.isConfigured) return
        scope.launch { MetriOwl.instance.support.registerPushToken(token, announcements) }
    }

    /**
     * A push of MetriOwl wakes the app only to read the state once (the only background request the SDK makes). Returns
     * whether the message was one of MetriOwl's (it carries `metriowl` or `conversation_id` in its data).
     */
    @JvmStatic
    fun onMessageReceived(data: Map<String, String>): Boolean {
        if (!isMetriOwlMessage(data)) return false
        if (MetriOwl.instance.isConfigured) scope.launch { MetriOwl.instance.support.refreshState(StateRefreshReason.Manual) }
        return true
    }

    @JvmStatic
    fun isMetriOwlMessage(data: Map<String, String>): Boolean = data.containsKey("metriowl") || data.containsKey(CONVERSATION_ID_KEY)

    /** The conversation a tapped notification refers to, from its intent extras. */
    @JvmStatic
    fun conversationIdFrom(intent: Intent?): String? = intent?.getStringExtra(CONVERSATION_ID_KEY)?.takeIf { it.isNotBlank() }
}

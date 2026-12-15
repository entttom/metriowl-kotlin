package com.metriowl.sdk.support

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class SupportCenterTest {
    private fun conversationJson(id: String = "00000000-0000-4000-8000-000000000001") = FakeTransport.fixture("05_conversation_create").body.let { String(it) }
        .replace("00000000-0000-4000-8000-000000000001", id)

    private fun created() = HttpResponse(201, mapOf("Content-Type" to "application/json"), conversationJson().toByteArray())
    private val draft get() = NewConversationDraft(ConversationCategory.Bug, "It breaks", "Crash")

    @Test
    fun registersOnceAndKeepsTheSecretInTheSecretStore() = runTest {
        val transport = scripted { r, _ -> if (r.path.endsWith("/state")) FakeTransport.fixture("02_state_empty") else FakeTransport.fixture("07_conversation_list") }
        val t = makeCenter(transport)
        t.center.refreshState(StateRefreshReason.Manual)
        t.center.conversations()
        t.center.conversations()
        assertEquals(1, transport.requests("/register").size)
        assertEquals(Placeholders.secret, t.secrets.secret("${Placeholders.appKey}|${Placeholders.installation}"))
        val authed = transport.requests("/conversations")
        assertEquals(2, authed.size)
        assertTrue(authed.all { it.header("X-Installation-Secret") == Placeholders.secret && it.header("X-Installation-Id") == Placeholders.installation })
        assertEquals(Placeholders.appKey, transport.requests("/register").single().header("App-Key"))
        assertEquals("android", JSONObject(String(transport.requests("/register").single().body!!)).getString("platform"))
    }

    @Test
    fun theSecretIsNeverWrittenToDisk() = runTest {
        val transport = scripted { r, _ -> if (r.path.endsWith("/state")) FakeTransport.fixture("03_state_with_unread_and_announcement") else created() }
        val t = makeCenter(transport)
        t.center.refreshState(StateRefreshReason.Manual)
        t.center.createConversation(draft)
        val content = t.directory.walkTopDown().filter { it.isFile }.joinToString("\n") { it.readText() }
        assertTrue(content.isNotEmpty())
        assertFalse(content.contains(Placeholders.secret))
    }

    @Test
    fun registersAgainAfterInvalidInstallationAndRepeatsTheRequestOnce() = runTest {
        var registrations = 0
        val transport = FakeTransport { r, _ ->
            when {
                r.path.endsWith("/register") -> { registrations++; FakeTransport.fixture("01_register") }
                registrations < 2 -> FakeTransport.fixture("18_error_invalid_installation")
                else -> FakeTransport.fixture("07_conversation_list")
            }
        }
        val t = makeCenter(transport)
        t.center.conversations()
        assertEquals(2, registrations)
        assertEquals(4, transport.requests.size)
    }

    @Test
    fun invalidInstallationIsNotRetriedMoreThanOnce() = runTest {
        val transport = FakeTransport { r, _ ->
            if (r.path.endsWith("/register")) FakeTransport.fixture("01_register") else FakeTransport.fixture("18_error_invalid_installation")
        }
        val t = makeCenter(transport)
        try {
            t.center.conversations()
            fail()
        } catch (error: SupportError.Api) {
            assertEquals("invalid_installation", error.code)
        }
        assertEquals(4, transport.requests.size)
    }

    @Test
    fun invalidAppKeyIsNotRetried() = runTest {
        val transport = FakeTransport { _, _ -> FakeTransport.fixture("17_error_invalid_app_key") }
        val t = makeCenter(transport)
        try {
            t.center.conversations()
            fail()
        } catch (error: SupportError.Api) {
            assertEquals("invalid_app_key", error.code)
            assertFalse(error.isRetryable)
        }
        assertEquals(1, transport.requests.size)
        assertNull(t.secrets.secret("${Placeholders.appKey}|${Placeholders.installation}"))
    }

    @Test
    fun notConfiguredWithoutInitialize() = runTest {
        val transport = FakeTransport { _, _ -> FakeTransport.fixture("07_conversation_list") }
        val t = makeCenter(transport, configured = false)
        try {
            t.center.conversations()
            fail()
        } catch (error: SupportError.NotConfigured) {
            assertNull(error.code)
        }
        assertTrue(transport.requests.isEmpty())
        assertFalse(t.center.isConfigured)
    }

    @Test
    fun sendsTheETagOfTheLastAnswerAndKeepsTheStateOn304() = runTest {
        val clock = TestClock()
        val transport = scripted { r, index ->
            if (r.header("If-None-Match") != null) FakeTransport.fixture("04_state_not_modified")
            else HttpResponse(200, mapOf("ETag" to "\"tag-1\""), FakeTransport.fixture("03_state_with_unread_and_announcement").body)
        }
        val t = makeCenter(transport, clock = clock)
        val first = t.center.refreshState(StateRefreshReason.Manual)
        assertEquals(1, first?.unread)
        val second = t.center.refreshState(StateRefreshReason.Manual)
        assertEquals("\"tag-1\"", transport.requests("/state").last().header("If-None-Match"))
        assertEquals(first, second)
        assertEquals(1, t.center.currentState?.unread)
    }

    @Test
    fun notModifiedStillRetriesPendingMessagesAndPushWithoutChangingTheState() = runTest {
        val clock = TestClock()
        var online = false
        val transport = scripted { r, _ ->
            when {
                r.path.endsWith("/state") -> FakeTransport.fixture(
                    if (r.header("If-None-Match") == null) "02_state_empty" else "04_state_not_modified"
                )
                !online -> FakeTransport.offline()
                r.path.endsWith("/push-token") -> FakeTransport.fixture("13_push_token_put")
                else -> created()
            }
        }
        val center = makeCenter(transport, clock = clock).center
        val initial = center.refreshState()
        center.registerPushToken(Placeholders.fcmToken)
        assertTrue(center.createConversation(draft) is ConversationSubmission.Queued)
        online = true
        clock.advance(45)
        assertEquals(initial, center.refreshState(StateRefreshReason.Poll))
        assertNotNull(transport.requests("/state").last().header("If-None-Match"))
        assertEquals(2, transport.requests("/push-token").size)
        assertFalse(center.hasPending)
        assertEquals(2, transport.requests("/conversations").size)
    }

    @Test
    fun failedReadReceiptDoesNotTriggerAConversationReload() = runTest {
        var online = false
        val transport = scripted { _, _ ->
            if (!online) FakeTransport.offline() else FakeTransport.fixture("23_error_rate_limited")
        }
        val center = makeCenter(transport).center
        val updates = mutableListOf<SupportUpdate>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { center.updates.collect { updates.add(it) } }
        center.markRead(Placeholders.conversation)
        online = true
        center.markRead(Placeholders.conversation)
        testScheduler.runCurrent()
        assertEquals(2, transport.requests("/read").size)
        assertTrue(updates.isEmpty())
    }

    @Test
    fun stateIsSurvivingARestart() = runTest {
        val transport = scripted { _, _ -> HttpResponse(200, mapOf("ETag" to "\"tag-1\""), FakeTransport.fixture("03_state_with_unread_and_announcement").body) }
        val first = makeCenter(transport)
        first.center.refreshState(StateRefreshReason.Manual)
        val again = makeCenter(transport, secrets = first.secrets, directory = first.directory)
        assertEquals(1, again.center.currentState?.unread)
        assertEquals(1, again.center.announcementToPresent()?.let { 1 })
        again.center.refreshState(StateRefreshReason.Manual)
        assertEquals("\"tag-1\"", transport.requests("/state").last().header("If-None-Match"))
    }

    @Test
    fun noPollingInTheBackground() = runTest {
        val transport = scripted { _, _ -> FakeTransport.fixture("02_state_empty") }
        val t = makeCenter(transport)
        t.center.setForeground(false)
        t.center.refreshState(StateRefreshReason.Poll)
        assertTrue(transport.requests.isEmpty())
        // A push may still read the state once.
        t.center.refreshState(StateRefreshReason.Manual)
        assertEquals(1, transport.requests("/state").size)
    }

    @Test
    fun backgroundPushReadsOnlyStateAndLeavesPendingWorkForTheForeground() = runTest {
        var online = false
        val transport = scripted { r, _ ->
            when {
                !online -> FakeTransport.offline()
                r.path.endsWith("/state") -> FakeTransport.fixture("02_state_empty")
                r.path.endsWith("/push-token") -> FakeTransport.fixture("13_push_token_put")
                else -> created()
            }
        }
        val clock = TestClock()
        val center = makeCenter(transport, clock = clock).center
        center.registerPushToken(Placeholders.fcmToken)
        center.createConversation(draft)
        center.setForeground(false)
        online = true
        clock.advance(10)
        center.refreshState()
        assertEquals(1, transport.requests("/state").size)
        assertEquals(1, transport.requests("/push-token").size)
        assertTrue(center.hasPending)
        center.setForeground(true)
        assertFalse(center.hasPending)
        assertEquals(2, transport.requests("/push-token").size)
    }

    @Test
    fun stateRequestsAreThrottledButChatOpenAlwaysReads() = runTest {
        val clock = TestClock()
        val transport = scripted { _, _ -> FakeTransport.fixture("02_state_empty") }
        val t = makeCenter(transport, clock = clock)
        t.center.refreshState(StateRefreshReason.Foreground)
        t.center.refreshState(StateRefreshReason.Foreground)
        assertEquals(1, transport.requests("/state").size)
        t.center.setChatOpen(true)
        assertEquals(2, transport.requests("/state").size)
        t.center.setChatOpen(false)
        clock.advance(6)
        t.center.refreshState(StateRefreshReason.Foreground)
        assertEquals(3, transport.requests("/state").size)
    }

    @Test
    fun pollDelayGrowsAfterFailuresAndRespectsRetryAfter() = runTest {
        val clock = TestClock()
        var answer = FakeTransport.fixture("23_error_rate_limited")
        val transport = scripted { _, _ -> answer }
        val t = makeCenter(transport, clock = clock)
        assertEquals(45.0, t.center.nextPollDelaySeconds(), 0.001)
        t.center.refreshState(StateRefreshReason.Manual)
        assertEquals(90.0, t.center.nextPollDelaySeconds(), 0.001)
        answer = HttpResponse(429, mapOf("Retry-After" to "300"), "{\"error\":\"rate_limited\",\"detail\":\"x\"}".toByteArray())
        t.center.refreshState(StateRefreshReason.Manual)
        assertTrue(t.center.nextPollDelaySeconds() >= 299.0)
    }

    @Test
    fun messageIsSentWithIdempotencyKeyAndNothingStaysQueued() = runTest {
        val transport = scripted { _, _ -> created() }
        val t = makeCenter(transport)
        val result = t.center.createConversation(draft)
        assertTrue(result is ConversationSubmission.Sent)
        val request = transport.requests("/conversations").single()
        assertEquals("POST", request.method)
        val key = request.header("Idempotency-Key")
        assertNotNull(key)
        val body = JSONObject(String(request.body!!))
        assertEquals("bug", body.getString("category"))
        assertEquals("It breaks", body.getString("body"))
        assertEquals("1765270800123456", body.getString("session_id"))
        assertEquals("2.4.1", body.getString("app_version"))
        assertTrue(body.getBoolean("diagnostics_consent"))
        assertFalse(t.center.hasPending)
        assertTrue(t.center.pendingMessages().isEmpty())
    }

    @Test
    fun offlineMessageIsQueuedAndRetriedWithTheSameIdempotencyKey() = runTest {
        var offline = true
        val transport = scripted { _, _ -> if (offline) FakeTransport.offline() else created() }
        val clock = TestClock()
        val t = makeCenter(transport, clock = clock)
        val result = t.center.createConversation(draft)
        assertTrue(result is ConversationSubmission.Queued)
        assertEquals(1, t.center.pendingMessages().size)
        assertEquals("It breaks", t.center.pendingMessages().single().body)
        assertEquals(ConversationCategory.Bug, t.center.pendingMessages().single().category)
        val firstKey = transport.requests("/conversations").single().header("Idempotency-Key")

        offline = false
        // A network change ignores the schedule.
        t.center.networkChanged(satisfied = true)
        assertFalse(t.center.hasPending)
        val keys = transport.requests("/conversations").map { it.header("Idempotency-Key") }
        assertEquals(listOf(firstKey, firstKey), keys)
    }

    @Test
    fun theQueueSurvivesARestart() = runTest {
        var offline = true
        val transport = scripted { _, _ -> if (offline) FakeTransport.offline() else created() }
        val first = makeCenter(transport)
        first.center.createConversation(draft)
        val key = transport.requests("/conversations").single().header("Idempotency-Key")
        offline = false
        val again = makeCenter(transport, secrets = first.secrets, directory = first.directory)
        assertEquals(1, again.center.pendingMessages().size)
        again.center.flushOutbox(ignoreSchedule = true)
        assertFalse(again.center.hasPending)
        assertEquals(key, transport.requests("/conversations").last().header("Idempotency-Key"))
    }

    @Test
    fun rateLimitKeepsTheItemAndWaitsForRetryAfter() = runTest {
        var limited = true
        val transport = scripted { _, _ -> if (limited) FakeTransport.fixture("23_error_rate_limited") else created() }
        val clock = TestClock()
        val t = makeCenter(transport, clock = clock)
        assertTrue(t.center.createConversation(draft) is ConversationSubmission.Queued)
        val before = transport.requests("/conversations").size
        t.center.flushOutbox(ignoreSchedule = false)
        assertEquals("not before Retry-After", before, transport.requests("/conversations").size)
        limited = false
        clock.advance(36)
        t.center.flushOutbox(ignoreSchedule = false)
        assertEquals("still waiting at 36 s", before, transport.requests("/conversations").size)
        clock.advance(10)
        t.center.flushOutbox(ignoreSchedule = false)
        assertFalse(t.center.hasPending)
    }

    @Test
    fun reconnectAndNewSubmissionsDoNotBypassRetryAfterEvenAfterARestart() = runTest {
        val clock = TestClock()
        var limited = true
        val transport = scripted { _, _ -> if (limited) FakeTransport.fixture("23_error_rate_limited") else created() }
        val first = makeCenter(transport, clock = clock)
        first.center.createConversation(draft)
        val key = transport.requests("/conversations").single().header("Idempotency-Key")
        limited = false
        val center = makeCenter(transport, first.secrets, first.directory, clock).center
        clock.advance(36)
        center.networkChanged(satisfied = true)
        assertTrue(center.createConversation(draft) is ConversationSubmission.Queued)
        assertEquals(1, transport.requests("/conversations").size)
        clock.advance(1)
        center.flushOutbox()
        assertEquals(3, transport.requests("/conversations").size)
        assertEquals(key, transport.requests("/conversations")[1].header("Idempotency-Key"))
        assertFalse(center.hasPending)
    }

    @Test
    fun discardWhileRetryingDoesNotReplaceTheNextMessage() = runTest {
        lateinit var center: SupportCenter
        var discard = false
        val transport = scripted { _, _ ->
            if (discard) center.discardPending(center.pendingMessages().first().id)
            FakeTransport.offline()
        }
        center = makeCenter(transport).center
        center.send(MessageDraft("one"), Placeholders.conversation)
        center.send(MessageDraft("two"), Placeholders.conversation)
        discard = true
        center.networkChanged(satisfied = true)
        assertEquals(listOf("two"), center.pendingMessages().map { it.body })
    }

    @Test
    fun permanentRefusalIsReportedAndNotRetried() = runTest {
        val transport = scripted { _, _ -> FakeTransport.fixture("21_error_invalid_category") }
        val t = makeCenter(transport)
        try {
            t.center.createConversation(draft)
            fail()
        } catch (error: SupportError.Api) {
            assertEquals("invalid_category", error.code)
        }
        assertFalse(t.center.hasPending)
        t.center.flushOutbox(ignoreSchedule = true)
        assertEquals(1, transport.requests("/conversations").size)
    }

    @Test
    fun refusalAfterOfflineSubmissionRemainsVisibleUntilDiscarded() = runTest {
        var online = false
        val transport = scripted { _, _ ->
            if (online) FakeTransport.fixture("21_error_invalid_category") else FakeTransport.offline()
        }
        val first = makeCenter(transport)
        assertTrue(first.center.createConversation(draft) is ConversationSubmission.Queued)
        online = true
        first.center.networkChanged(true)
        val center = makeCenter(transport, first.secrets, first.directory).center
        val failed = center.pendingMessages().single()
        assertNotNull(failed.failureDetail)
        assertEquals(draft.body, failed.body)
        assertFalse(center.hasPending)
        center.flushOutbox(ignoreSchedule = true)
        assertEquals(2, transport.requests("/conversations").size)
        center.discardPending(failed.id)
        assertTrue(center.pendingMessages().isEmpty())
    }

    @Test
    fun orderIsKeptWhenTheFirstItemMustWait() = runTest {
        val transport = scripted { _, _ -> FakeTransport.offline() }
        val t = makeCenter(transport)
        t.center.send(MessageDraft("one"), Placeholders.conversation)
        t.center.send(MessageDraft("two"), Placeholders.conversation)
        assertEquals(listOf("one", "two"), t.center.pendingMessages().map { it.body })
        // The second item was not tried: the first one stopped the run.
        assertEquals(listOf("one"), transport.requests("/messages").map { JSONObject(String(it.body!!)).getString("body") }.distinct())
    }

    @Test
    fun validationBeforeQueueing() = runTest {
        val transport = scripted { _, _ -> created() }
        val t = makeCenter(transport)
        fun code(block: suspend () -> Unit): String? = try { kotlinx.coroutines.runBlocking { block() }; null } catch (e: SupportError.Api) { e.code }
        assertEquals("message_required", code { t.center.createConversation(NewConversationDraft(ConversationCategory.Bug, "   ")) })
        assertEquals("message_too_long", code { t.center.createConversation(NewConversationDraft(ConversationCategory.Bug, "x".repeat(8001))) })
        assertEquals("subject_too_long", code { t.center.createConversation(NewConversationDraft(ConversationCategory.Bug, "x", "s".repeat(201))) })
        assertEquals("too_many_attachments", code { t.center.send(MessageDraft("x", List(6) { DraftImage(byteArrayOf(1)) }), "c") })
        assertTrue(transport.requests.isEmpty())
        assertFalse(t.center.hasPending)
    }

    @Test
    fun announcementIsRememberedLocallyWhenTheReceiptFails() = runTest {
        var offline = false
        val transport = scripted { r, _ ->
            when {
                r.path.endsWith("/state") -> HttpResponse(200, mapOf("ETag" to "\"t\""), FakeTransport.fixture("03_state_with_unread_and_announcement").body)
                offline -> FakeTransport.offline()
                else -> FakeTransport.fixture("12_announcement_receipt")
            }
        }
        val t = makeCenter(transport)
        t.center.refreshState(StateRefreshReason.Manual)
        val announcement = t.center.announcementToPresent()!!
        offline = true
        t.center.reportAnnouncement(announcement.id, AnnouncementReceiptKind.Shown)
        assertNull(t.center.announcementToPresent())

        // App restarts: the state still lists the announcement (the server never heard of "shown"), but it does not return.
        val again = makeCenter(transport, secrets = t.secrets, directory = t.directory)
        assertNull(again.center.announcementToPresent())
        assertTrue(again.center.hasPending)

        offline = false
        again.center.networkChanged(satisfied = true)
        assertFalse(again.center.hasPending)
        val body = JSONObject(String(transport.requests("/receipt").last().body!!))
        assertEquals("shown", body.getString("kind"))
    }

    @Test
    fun receiptIsSentOncePerKind() = runTest {
        val transport = scripted { _, _ -> FakeTransport.fixture("12_announcement_receipt") }
        val t = makeCenter(transport)
        t.center.reportAnnouncement(Placeholders.announcement, AnnouncementReceiptKind.Shown)
        t.center.reportAnnouncement(Placeholders.announcement, AnnouncementReceiptKind.Clicked)
        assertEquals(listOf("shown", "clicked"), transport.requests("/receipt").map { JSONObject(String(it.body!!)).getString("kind") })
    }

    @Test
    fun receiptOfAWithdrawnAnnouncementIsDropped() = runTest {
        val transport = scripted { _, _ -> FakeTransport.fixture("19_error_not_found") }
        val t = makeCenter(transport)
        t.center.reportAnnouncement(Placeholders.announcement, AnnouncementReceiptKind.Shown)
        assertFalse(t.center.hasPending)
        assertEquals(1, transport.requests("/receipt").size)
    }

    @Test
    fun pushTokenIsSentAsFcmAndRetriedWithTheNextState() = runTest {
        var failing = true
        val transport = scripted { r, _ ->
            when {
                r.path.endsWith("/state") -> FakeTransport.fixture("02_state_empty")
                failing -> FakeTransport.offline()
                else -> FakeTransport.fixture("13_push_token_put")
            }
        }
        val clock = TestClock()
        val t = makeCenter(transport, clock = clock)
        t.center.registerPushToken(Placeholders.fcmToken, announcements = true)
        assertEquals(1, transport.requests("/push-token").size)
        val body = JSONObject(String(transport.requests("/push-token").single().body!!))
        assertEquals("fcm", body.getString("provider"))
        assertEquals(Placeholders.fcmToken, body.getString("token"))
        assertTrue(body.getBoolean("announcements"))
        assertFalse(body.has("environment"))
        assertEquals("PUT", transport.requests("/push-token").single().method)

        failing = false
        t.center.refreshState(StateRefreshReason.Manual)
        assertEquals(2, transport.requests("/push-token").size)
        // Synced: no third call.
        clock.advance(10)
        t.center.refreshState(StateRefreshReason.Manual)
        assertEquals(2, transport.requests("/push-token").size)
    }

    @Test
    fun lateRegistrationCannotUndoAnAnnouncementOptOut() = runTest {
        val releaseRegistration = CompletableDeferred<Unit>()
        var serverChoice: Boolean? = null
        val transport = object : HttpTransport {
            override suspend fun send(request: HttpRequest): HttpResponse {
                if (request.path.endsWith("/register")) return FakeTransport.fixture("01_register")
                val enabled = JSONObject(String(request.body!!)).getBoolean("announcements")
                if (enabled) releaseRegistration.await()
                serverChoice = enabled
                return FakeTransport.fixture("13_push_token_put")
            }
        }
        val t = makeCenter(transport)
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            t.center.registerPushToken(Placeholders.fcmToken, announcements = true)
        }
        val second = launch(start = CoroutineStart.UNDISPATCHED) { t.center.setAnnouncementPush(false) }
        releaseRegistration.complete(Unit)
        first.join()
        second.join()
        assertEquals(false, t.storage.load().push?.announcements)
        assertEquals(false, serverChoice)
    }

    @Test
    fun announcementPushChoiceIsReportedWithTheToken() = runTest {
        val transport = scripted { _, _ -> FakeTransport.fixture("13_push_token_put") }
        val t = makeCenter(transport)
        t.center.setAnnouncementPush(true)
        assertTrue("without a token there is nothing to report", transport.requests("/push-token").isEmpty())
        t.center.registerPushToken(Placeholders.fcmToken)
        t.center.setAnnouncementPush(false)
        val last = JSONObject(String(transport.requests("/push-token").last().body!!))
        assertFalse(last.getBoolean("announcements"))
    }

    @Test
    fun removingThePushTokenCallsDelete() = runTest {
        val transport = scripted { r, _ -> if (r.method == "DELETE") FakeTransport.fixture("14_push_token_delete") else FakeTransport.fixture("13_push_token_put") }
        val t = makeCenter(transport)
        t.center.registerPushToken(Placeholders.fcmToken)
        t.center.removePushToken()
        assertEquals("DELETE", transport.requests("/push-token").last().method)
    }

    @Test
    fun deleteEverythingWipesTheDevice() = runTest {
        val transport = scripted { r, _ ->
            when {
                r.method == "DELETE" -> FakeTransport.fixture("15_installation_delete")
                r.path.endsWith("/state") -> HttpResponse(200, mapOf("ETag" to "\"t\""), FakeTransport.fixture("03_state_with_unread_and_announcement").body)
                else -> created()
            }
        }
        val t = makeCenter(transport)
        t.center.refreshState(StateRefreshReason.Manual)
        t.center.deleteEverything()
        assertNull(t.secrets.secret("${Placeholders.appKey}|${Placeholders.installation}"))
        assertNull(t.center.currentState)
        assertFalse(t.center.hasPending)
        assertEquals("DELETE", transport.requests("/installation").single().method)
        // The next call registers a new installation secret.
        t.center.conversations()
        assertEquals(2, transport.requests("/register").size)
    }

    @Test
    fun attachmentsAreFetchedWithTheAuthHeaders() = runTest {
        val transport = scripted { _, _ -> HttpResponse(200, mapOf("Content-Type" to "image/jpeg"), byteArrayOf(1, 2, 3)) }
        val t = makeCenter(transport)
        val bytes = t.center.data("/api/v0/support/attachments/abc")
        assertEquals(listOf<Byte>(1, 2, 3), bytes.toList())
        assertEquals(Placeholders.secret, transport.requests("/attachments/abc").single().header("X-Installation-Secret"))
        try {
            t.center.data("https://evil.example/x")
            fail()
        } catch (_: SupportError.InvalidResponse) {
        }
    }

    @Test
    fun aShadowBannedInstallationLooksLikeAnyOther() = runTest {
        // The server answers a blocked installation exactly like others (docs/SUPPORT_PROTOCOL.md, section 10): the client has
        // no field to read and no branch to take. The same fixtures drive the whole flow.
        val transport = scripted { _, _ -> created() }
        val t = makeCenter(transport)
        val result = t.center.createConversation(draft)
        assertTrue(result is ConversationSubmission.Sent)
        assertEquals(ConversationStatus.Open, (result as ConversationSubmission.Sent).conversation.status)
    }

    @Test
    fun diagnosticsAreCapturedFromTheProviderOnlyWhenAllowed() = runTest {
        val transport = scripted { _, _ -> created() }
        val t = makeCenter(transport)
        t.center.setAppStateProvider { JSONObject().put("screen", "settings") }
        t.center.createConversation(NewConversationDraft(ConversationCategory.Bug, "x", diagnosticsConsent = false))
        val without = JSONObject(String(transport.requests("/conversations").last().body!!))
        assertFalse(without.has("app_state"))
        assertFalse(without.has("session_id"))
        assertEquals("2.4.1", without.getString("app_version"))
        t.center.createConversation(NewConversationDraft(ConversationCategory.Bug, "x", diagnosticsConsent = true))
        val with = JSONObject(String(transport.requests("/conversations").last().body!!))
        assertEquals("settings", with.getJSONObject("app_state").getString("screen"))
        assertEquals("1765270800123456", with.getString("session_id"))
        assertNotEquals(without.toString(), with.toString())
    }

    @Test
    fun anAppStateOverTheLimitIsDropped() {
        val t = makeCenter(scripted { _, _ -> created() })
        t.center.setAppStateProvider { JSONObject().put("blob", "x".repeat(20_000)) }
        assertNull(t.center.captureDiagnostics().appState)
        t.center.setAppStateProvider { JSONObject().put("ok", 1) }
        assertNotNull(t.center.captureDiagnostics().appState)
    }

    @Test
    fun conversationDetailAndRatingUseTheRecordedPaths() = runTest {
        val transport = scripted { r, _ -> if (r.path.endsWith("/rating")) FakeTransport.fixture("11_conversation_rating") else FakeTransport.fixture("08_conversation_get") }
        val t = makeCenter(transport)
        val conversation = t.center.conversation(Placeholders.conversation)
        assertEquals(2, conversation.messages.size)
        t.center.rate(Placeholders.conversation, ConversationRating.Helpful)
        assertEquals("helpful", JSONObject(String(transport.requests("/rating").single().body!!)).getString("rating"))
    }
}

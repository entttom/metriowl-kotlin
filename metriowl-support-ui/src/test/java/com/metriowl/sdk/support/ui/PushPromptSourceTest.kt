package com.metriowl.sdk.support.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The explanation before the system permission dialog follows Apple's App Review guideline 5.1.1(iv), which this SDK
 * applies on Android too: one neutral button, no way to postpone or skip, and Continue opens the system dialog right away.
 * These tests read the source of the screen, so a later change cannot add a "Not now" or an "Allow" button unnoticed.
 */
class PushPromptSourceTest {
    private val push = SourceFiles.file("src/main/java/com/metriowl/sdk/support/ui/Push.kt").readText()
    private val prompt: String = push.substringAfter("// BEGIN PushPrompt").substringBefore("// END PushPrompt")

    private fun value(file: String, name: String): String =
        Regex("<string name=\"$name\">([^<]*)</string>").find(SourceFiles.file(file).readText())!!.groupValues[1]

    @Test
    fun promptUsesOnlyTheNeutralContinueText() {
        assertTrue(prompt.isNotBlank())
        assertEquals("Continue", value("src/main/res/values/strings.xml", "metriowl_continue_action"))
        assertEquals("Weiter", value("src/main/res/values-de/strings.xml", "metriowl_continue_action"))
        val texts = Regex("R\\.string\\.(metriowl_\\w+)").findAll(prompt).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("metriowl_replies_notifications", "metriowl_push_explain", "metriowl_continue_action"), texts)
    }

    @Test
    fun promptHasExactlyOneButtonAndNoWayToSkip() {
        assertEquals(1, Regex("\\bButton\\(").findAll(prompt).count())
        assertFalse(prompt.contains("TextButton"))
        assertFalse(prompt.contains("OutlinedButton"))
        assertFalse(prompt.contains("IconButton"))
        assertFalse(prompt.contains("metriowl_close"))
        assertFalse(prompt.contains("metriowl_not_now"))
        assertFalse(prompt.contains("metriowl_cancel"))
        assertFalse(prompt.contains("onDismissRequest"))
    }

    @Test
    fun backIsSwallowedAndTheDialogCannotBeDismissed() {
        assertTrue(prompt.contains("BackHandler(enabled = true)"))
        assertTrue(push.contains("dismissOnBackPress = false"))
        assertTrue(push.contains("dismissOnClickOutside = false"))
        assertTrue(push.contains("onDismissRequest = {}"))
    }

    @Test
    fun continueTriggersTheSystemDialogRightAway() {
        val onClick = prompt.substringAfter("onClick = {").substringBefore("enabled = ")
        assertTrue(onClick.contains("launcher.launch(Manifest.permission.POST_NOTIFICATIONS)"))
        assertFalse("nothing may come between the tap and the system dialog on Android 13+", onClick.contains("delay("))
        // The only call that asks the system for the permission is inside the prompt.
        assertEquals(1, Regex("launcher\\.launch\\(Manifest\\.permission\\.POST_NOTIFICATIONS\\)").findAll(push).count())
        assertEquals(1, Regex("RequestPermission\\(\\)").findAll(push).count())
    }

    @Test
    fun noOtherFileAsksForTheNotificationPermission() {
        for (file in SourceFiles.uiSources().filter { it.name != "Push.kt" }) {
            val text = file.readText()
            assertFalse("${file.name} must not ask for notifications", text.contains("POST_NOTIFICATIONS") || text.contains("RequestPermission"))
        }
    }

    @Test
    fun afterADenialTheSdkExplainsAndLinksToTheSettings() {
        val denied = push.substringAfter("internal fun PushDeniedContent").substringBefore("@Composable\nprivate fun PromptLayout")
        assertTrue(denied.contains("metriowl_notifications_denied_hint"))
        assertTrue(denied.contains("openSystemSettings"))
        assertFalse(denied.contains("launch("))
        assertTrue(push.contains("Settings.ACTION_APP_NOTIFICATION_SETTINGS"))
        // The router decides by the status: a denied permission never shows the explanation with the Continue button again.
        assertTrue(push.contains("PushStatus.Denied -> PushDeniedContent(onFinished)"))
        assertTrue(push.contains("PushStatus.NotDetermined -> PushPromptContent(onFinished)"))
    }

    @Test
    fun noPromptTextTellsTheUserHowToAnswer() {
        for (file in listOf("src/main/res/values/strings.xml", "src/main/res/values-de/strings.xml")) {
            val text = SourceFiles.file(file).readText()
            for (key in listOf("metriowl_continue_action", "metriowl_replies_notifications")) {
                val v = value(file, key).lowercase()
                for (forbidden in listOf("allow", "erlauben", "zugriff gewähren", "enable", "aktivieren")) assertFalse("$key says $forbidden", v.contains(forbidden))
            }
            assertTrue(text.contains("metriowl_continue_action"))
        }
    }
}

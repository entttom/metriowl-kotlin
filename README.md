# MetriOwl SDK for Android

Analytics and in-app support for apps that use a [MetriOwl](https://metriowl.com) server. Fork of
[aptabase-kotlin](https://github.com/aptabase/aptabase-kotlin) (MIT). minSdk 26, Kotlin, Jetpack Compose (Material 3).

| Module | Artifact | What it does |
| --- | --- | --- |
| `metriowl` | `com.github.entttom.metriowl-kotlin:metriowl` | Events and error reports (Aptabase-compatible) |
| `metriowl-support` | `…:metriowl-support` | Support client without UI: conversations, photos, announcements, push token |
| `metriowl-support-ui` | `…:metriowl-support-ui` | Compose screens, bubble, announcements, pre-prompt for notifications |

## Install (JitPack)

```groovy
// settings.gradle
dependencyResolutionManagement { repositories { google(); mavenCentral(); maven { url 'https://jitpack.io' } } }

// app/build.gradle
dependencies {
    implementation 'com.github.entttom.metriowl-kotlin:metriowl:0.3.0'             // analytics only
    implementation 'com.github.entttom.metriowl-kotlin:metriowl-support:0.3.0'     // + support client
    implementation 'com.github.entttom.metriowl-kotlin:metriowl-support-ui:0.3.0'  // + Compose UI
}
```

`metriowl-support-ui` needs `compileSdk 37.2` or newer (Compose 1.13).

## Analytics

```kotlin
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        MetriOwl.instance.initialize(this, "A-SH-YOURAPPKEY", InitOptions(host = "https://app.example.com"))
        MetriOwl.instance.trackEvent("app_started")
    }
}
MetriOwl.instance.trackEvent("button_tapped", mapOf("screen" to "home"))
MetriOwl.instance.trackError(exception)
```

Events are sent in batches (at most 25 per request); 5xx and network errors are retried, 4xx are not. A session ends after one
hour. The installation ID is stored exactly where the Aptabase SDK keeps it, so an app that switches from Aptabase keeps its
installations. Every event carries it as `installation_id`; `InitOptions(host = ..., sendsInstallationId = false)` sends
events without it, and MetriOwl then counts sessions instead of installations.

## Support client

```kotlin
val support = MetriOwl.instance.support
val result = support.createConversation(NewConversationDraft(ConversationCategory.Bug, "It crashes", "Crash on start"))
// Sent(conversation) or Queued(pending): offline messages are kept and sent later with the same Idempotency-Key
support.send(MessageDraft("More details", listOf(DraftImage(jpegBytes, redactions))), conversationId)
```

Errors are typed (`SupportError.Api`, `Transport`, `InvalidImage`, …). 429 answers pause the queue until `Retry-After`.

## Compose UI

```kotlin
setContent {
    MetriOwlTheme {                       // Automatic, Light or Dark: MetriOwlUi.appearance
        MetriOwlMessenger(MessengerOptions(shakeToReport = true, screenshotPrompt = true, crashFollowUp = true)) {
            MyApp()
        }
    }
}
```

* Speech bubble for new replies, animated chat window (a cross-fade instead of the spring when animations are off)
* Help & Feedback: several conversations, photos with cover-up editor, list and conversation side by side from 600 dp
* One-time announcement popup with call to action; the receipt is sent once
* Shake (accelerometer), screenshot (Android 14+, `DETECT_SCREEN_CAPTURE`, attaches a picture of your window) and a follow-up
  after a crash on the next start; the team can switch each off in MetriOwl
* Users can turn off shake-to-report in Help & Feedback; for your own settings screen there is `MetriOwlShakeToggle()` or
  `MetriOwlShakeSetting.setEnabled(context, false)`
* German and English; `MetriOwlUi.appearance` overrides light/dark for the SDK screens

### Notifications (FCM)

The SDK has no Firebase dependency. Forward three calls:

```kotlin
class AppMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) = MetriOwlPush.onNewToken(token)
    override fun onMessageReceived(m: RemoteMessage) { if (!MetriOwlPush.onMessageReceived(m.data)) { /* your push */ } }
}
MetriOwlPush.onPermissionGranted = { FirebaseMessaging.getInstance().token.addOnSuccessListener { MetriOwlPush.onNewToken(it) } }
```

`MetriOwlPushPrompt(visible, onFinished)` shows the explanation before the Android 13 permission dialog. Following App Review
guideline 5.1.1(iv) it has one neutral "Continue" button, no skip, swallows Back, and Continue opens the system dialog at once.
After a denial it explains and links to the notification settings.

`metriowl-support-ui` declares `POST_NOTIFICATIONS` and `DETECT_SCREEN_CAPTURE`. An app without support push removes the
first one in its own manifest:

```xml
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" tools:node="remove" />
```

## Privacy

* The installation secret is encrypted with an Android Keystore key and stored in `noBackupFilesDir`: not backed up, not
  transferred. Copy `metriowl_backup_rules.xml` / `metriowl_data_extraction_rules.xml` (shipped in `metriowl-support`) into
  your manifest as a second line of defence.
* Photos are re-encoded before upload: no EXIF/GPS, at most 2048 px, covered areas burnt into the pixels.
* Diagnostics (app version, session, optional app state from `setAppStateProvider`) are sent only when the user agrees.
* The only background request is the state read after a push; nothing is polled in the background.

## Try it

```
python3 tools/mock-server/server.py        # local stand-in for the server, port 8765
./gradlew :example:installDebug            # the emulator reaches the host as 10.0.2.2
```

## Develop

`./gradlew build test` (JDK 17). Protocol tests use the 24 recorded fixtures of the server (`metriowl-support/src/test/resources`).

## License

MIT, see [LICENSE](LICENSE).

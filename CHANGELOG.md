## 0.3.0

* `InitOptions(sendsInstallationId = false)` sends events without `installation_id` (MetriOwl then counts sessions
  instead of installations), as in the Swift SDK; the default stays `true`. Support keeps using the installation id

## 0.2.0

* Users can turn off shake-to-report: `SupportScreen` shows a "Shake to report a problem" switch when the app uses `MessengerOptions(shakeToReport = true)` and the team allows it; `MetriOwlShakeToggle` and `MetriOwlShakeSetting` put the same choice into your own settings

## 0.1.1

* The "Also tell me about news" switch starts off: announcement pushes are opt-in, and the switch now shows what the server knows
* `installUncaughtExceptionMarker` documents what it does: it leaves the marker, the next start reads it

## 0.1.0

First release of the MetriOwl SDK for Android, a fork of aptabase-kotlin.

* `metriowl`: Aptabase-compatible analytics (events, errors) for a MetriOwl server; the installation ID stays compatible with the Aptabase SDK (`noBackupFilesDir/analytics-installation-id`)
* `metriowl-support`: in-app support client (registration, Keystore-encrypted secret kept out of backups, offline queue with Idempotency-Key, ETag polling with backoff, image sanitizing with redaction, diagnostics, announcements, FCM token sync)
* `metriowl-support-ui`: Jetpack Compose UI (Help & Feedback with list-detail on tablets, chat with photos, redaction editor, speech bubble, announcements, shake/screenshot/crash triggers, notification pre-prompt), light/dark/automatic, German and English
* Example app and a local mock server (`tools/mock-server`)
* minSdk 26, AGP 9.5, Gradle 9.6, Kotlin 2.3

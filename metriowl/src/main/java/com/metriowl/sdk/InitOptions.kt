package com.metriowl.sdk

/**
 * Initialization options for the client.
 *
 * @param host The base URL of your MetriOwl server, for example `https://app.metriowl.com`. Required: without it
 *   tracking is disabled.
 * @param flushIntervalMillis A custom interval for sending queued events (default 60 s, 2 s in debug builds).
 * @param trackingMode [TrackingMode.asDebug], [TrackingMode.asRelease] or [TrackingMode.readFromEnvironment] (default).
 * @param appVersion Overrides the app version. A blank value is ignored and the version from the package info is used.
 * @param installationId Use this installation id instead of the stored one (8 to 64 characters of `A-Z a-z 0-9 _ -`).
 *   Pass the id your app used with the Aptabase SDK if you kept it somewhere else than the default file, see
 *   [InstallationIdentity]. An invalid id is ignored.
 * @param sendsInstallationId Adds the installation id to every event as `installation_id` (the default). Pass `false`
 *   for anonymous events: MetriOwl then counts sessions instead of installations. Support still uses the id, but only
 *   once the installation registers.
 */
class InitOptions @JvmOverloads constructor(
    host: String? = null,
    flushIntervalMillis: Long? = null,
    val trackingMode: TrackingMode = TrackingMode.readFromEnvironment,
    appVersion: String? = null,
    installationId: String? = null,
    val sendsInstallationId: Boolean = true
) {
    val host: String? = host
    val flushIntervalMillis: Long? = flushIntervalMillis?.takeIf { it > 0 }
    val appVersion: String? = appVersion?.takeIf { it.isNotBlank() }
    val installationId: String? = installationId?.takeIf { InstallationIdentity.isValid(it) }
}

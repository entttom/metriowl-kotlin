package com.metriowl.sdk

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/** What the other MetriOwl modules need to know about the running client. */
data class MetriOwlConfiguration(
    /** The public App Key (`A-SH-...`). */
    val appKey: String,
    /** The base URL of the MetriOwl server, without a trailing slash. */
    val baseUrl: String,
    /** The random id of this installation (see [InstallationIdentity]). */
    val installationId: String,
    /** The app version sent with events. */
    val appVersion: String,
    /** The build number sent with events. */
    val appBuildNumber: String,
    /** The device language (`de`, `en`, ...). */
    val locale: String
)

/**
 * The MetriOwl client used to track events and errors.
 *
 * ```kotlin
 * MetriOwl.instance.initialize(applicationContext, "A-SH-1234567890", InitOptions(host = "https://metriowl.example.com"))
 * MetriOwl.instance.trackEvent("level_finished", mapOf("score" to 42))
 * ```
 */
class MetriOwl private constructor() {
    private val clientRef = AtomicReference<MetriOwlClient?>(null)
    private val configurationRef = AtomicReference<MetriOwlConfiguration?>(null)
    private val foregroundListeners = CopyOnWriteArrayList<(Boolean) -> Unit>()
    private val markerFileRef = AtomicReference<File?>(null)

    @Volatile
    private var application: Application? = null
    private var lifecycleCallbacks: Application.ActivityLifecycleCallbacks? = null

    @Volatile
    private var startedActivities = 0

    /** The settings the client was initialized with, or `null` while tracking is disabled. */
    val configuration: MetriOwlConfiguration? get() = configurationRef.get()

    /** The id of the current analytics session, or `null` while tracking is disabled. */
    val sessionId: String? get() = clientRef.get()?.currentSessionId

    /** The application context given to [initialize], or `null` before. */
    val applicationContext: Context? get() = application

    /** Whether [initialize] ran with a valid key and host. */
    val isConfigured: Boolean get() = configurationRef.get() != null

    /** Whether the app has at least one visible activity. */
    val isInForeground: Boolean get() = startedActivities > 0

    /**
     * Initializes the client with the given App Key.
     *
     * @param context Any context; the application context is used.
     * @param appKey The App Key of your app (`A-SH-...`).
     * @param options Initialization options. `InitOptions(host = ...)` is required.
     */
    @JvmOverloads
    fun initialize(context: Context, appKey: String, options: InitOptions? = null) {
        val parts = appKey.split("-")
        if (parts.size != 3 || !HOSTS.containsKey(parts[1])) {
            println("MetriOwl: The App Key $appKey is invalid. Tracking will be disabled.")
            return
        }
        val baseUrl = resolveBaseUrl(parts[1], options?.host) ?: return
        val trimmed = baseUrl.trimEnd('/')
        val app = context.applicationContext as Application
        val env = EnvironmentInfo.get(app)
        if (options != null && options.trackingMode != TrackingMode.readFromEnvironment) {
            env.isDebug = options.trackingMode == TrackingMode.asDebug
        }
        options?.appVersion?.let { env.appVersion = it }

        val installationId = InstallationIdentity.resolve(app, override = options?.installationId)
        val markerFile = FatalErrorMarker.defaultFile(app)
        markerFileRef.set(markerFile)

        val configuration = MetriOwlConfiguration(
            appKey = appKey,
            baseUrl = trimmed,
            installationId = installationId,
            appVersion = env.appVersion,
            appBuildNumber = env.appBuildNumber,
            locale = env.locale
        )
        val interval = options?.flushIntervalMillis ?: if (env.isDebug) 2_000L else 60_000L
        val eventInstallationId = installationId.takeIf { options?.sendsInstallationId != false }
        val client = MetriOwlClient(appKey, trimmed, env, interval, eventInstallationId, markerFile = markerFile)
        clientRef.getAndSet(client)?.shutdown()
        configurationRef.set(configuration)
        observeLifecycle(app)
        // The app may be initialized after its first activity started: deliver right away.
        client.startPolling()
    }

    /**
     * Tracks an event.
     *
     * @param eventName The name of the event.
     * @param props Additional properties. Supported values: String, Int, Long, Double, Float and Boolean. An event with
     *   other values is discarded.
     */
    @JvmOverloads
    fun trackEvent(eventName: String, props: Map<String, Any> = emptyMap()) {
        val client = clientRef.get() ?: return
        val sanitized = Event.sanitizeProps(props)
        if (sanitized == null) {
            println("MetriOwl: Props of event $eventName have an unsupported value type. Supported types are: String, Int, Long, Double, Float and Boolean. The event will be discarded.")
            return
        }
        client.trackEvent(eventName, sanitized)
    }

    /**
     * Tracks an error you have caught and handled.
     *
     * @param error The error to report.
     * @param fatal Whether the app cannot recover from the error. Fatal errors are reported with severity `fatal` and
     *   kind `crash`, and leave a [FatalErrorMarker] so that the next start can offer a follow-up.
     */
    @JvmOverloads
    fun trackError(error: Throwable, fatal: Boolean = false) {
        clientRef.get()?.trackError(error, fatal)
    }

    /** Forces all queued events to be sent to the server asynchronously. Returns before they have been sent. */
    fun flush() {
        clientRef.get()?.flushAsync()
    }

    /**
     * Leaves a [FatalErrorMarker] when the app ends because of an uncaught exception, then hands over to the handler that
     * was installed before (so Crashlytics and the system dialog keep working). Nothing is sent while the app dies: the
     * next start reads the marker with [takeFatalErrorMarker] (the crash follow-up of the support UI does that).
     */
    fun installUncaughtExceptionMarker() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is MarkerHandler) return
        Thread.setDefaultUncaughtExceptionHandler(MarkerHandler(previous, this))
    }

    /** The note of the last run's fatal error, if any. Returns it once. */
    fun takeFatalErrorMarker(): FatalErrorMarker? = markerFileRef.get()?.let { FatalErrorMarker.take(it) }

    /** Listener that is called with `true` when the app comes to the foreground and `false` when it leaves it. */
    fun addForegroundListener(listener: (Boolean) -> Unit) {
        foregroundListeners.add(listener)
    }

    fun removeForegroundListener(listener: (Boolean) -> Unit) {
        foregroundListeners.remove(listener)
    }

    private class MarkerHandler(
        private val previous: Thread.UncaughtExceptionHandler?,
        private val owner: MetriOwl
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, throwable: Throwable) {
            try {
                val client = owner.clientRef.get()
                val file = owner.markerFileRef.get()
                if (client != null && file != null) {
                    FatalErrorMarker.record(file, client.currentSessionId, "${throwable.javaClass.name}: ${throwable.message.orEmpty()}")
                }
            } finally {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    private fun observeLifecycle(app: Application) {
        if (application != null) return
        application = app
        val callbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
                if (startedActivities == 1) {
                    clientRef.get()?.startPolling()
                    foregroundListeners.forEach { it(true) }
                }
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = maxOf(0, startedActivities - 1)
                if (startedActivities == 0) {
                    clientRef.get()?.stopPolling()
                    foregroundListeners.forEach { it(false) }
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }
        lifecycleCallbacks = callbacks
        app.registerActivityLifecycleCallbacks(callbacks)
    }

    private fun resolveBaseUrl(region: String, host: String?): String? {
        var baseUrl = HOSTS[region] ?: return null
        if (region == "SH") {
            if (host.isNullOrEmpty()) {
                println("MetriOwl: Host parameter must be defined (InitOptions(host = ...)). Tracking will be disabled.")
                return null
            }
            baseUrl = host
        } else if (!host.isNullOrEmpty()) {
            baseUrl = host
        }
        return baseUrl
    }

    companion object {
        private val HOSTS = mapOf(
            "DEV" to "http://localhost:3000",
            "SH" to ""
        )

        /** The shared client. */
        @JvmStatic
        val instance = MetriOwl()
    }
}

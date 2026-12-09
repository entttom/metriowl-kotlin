package com.metriowl.sdk

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** Where the SDK does its work: one background thread. Tests run everything inline. */
internal interface BackgroundRunner {
    fun execute(task: Runnable)

    /** Runs [task] every [periodMillis] until the returned handle is closed. */
    fun repeat(periodMillis: Long, task: Runnable): AutoCloseable

    fun shutdown()
}

internal class ThreadBackgroundRunner : BackgroundRunner {
    private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "metriowl-sender").apply { isDaemon = true }
    }

    override fun execute(task: Runnable) {
        try {
            executor.execute(task)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Shut down: a newer client took over.
        }
    }

    override fun repeat(periodMillis: Long, task: Runnable): AutoCloseable {
        val future = executor.scheduleWithFixedDelay(task, periodMillis, periodMillis, TimeUnit.MILLISECONDS)
        return AutoCloseable { future.cancel(false) }
    }

    override fun shutdown() {
        executor.shutdown()
    }
}

/** Tracks events and errors: builds them, queues them and sends them in the background. */
internal class MetriOwlClient(
    appKey: String,
    baseUrl: String,
    private val env: EnvironmentInfo,
    private val flushIntervalMillis: Long,
    private val installationId: String?,
    poster: HttpPoster = UrlConnectionPoster(),
    private val markerFile: File? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val runner: BackgroundRunner = ThreadBackgroundRunner()
) {
    private val sessionLock = Any()
    private var sessionId: String = newSessionId(clock())
    private var lastTouched: Long = clock()
    private var timer: AutoCloseable? = null

    private val headers = mapOf(
        "Content-Type" to "application/json",
        "App-Key" to appKey,
        "User-Agent" to "${env.osName}/${env.osVersion} ${env.locale}"
    )
    private val eventDispatcher = EventDispatcher(poster, baseUrl, headers)
    private val errorDispatcher = ErrorDispatcher(poster, baseUrl, headers)

    /** The id of the current analytics session (a new one starts after an hour of inactivity). */
    val currentSessionId: String get() = synchronized(sessionLock) { sessionId }

    val queuedEvents: Int get() = eventDispatcher.size
    val queuedErrors: Int get() = errorDispatcher.size

    fun trackEvent(eventName: String, props: Map<String, Any>) {
        val session = evaluateSession()
        val allProps = LinkedHashMap(props)
        if (installationId != null && !allProps.containsKey("installation_id")) allProps["installation_id"] = installationId
        eventDispatcher.enqueue(Event(clock(), session, eventName, env, SDK_VERSION, allProps))
    }

    fun trackError(error: Throwable, fatal: Boolean) {
        val session = evaluateSession()
        val report = ErrorReport.build(error, fatal, session, SDK_VERSION, env, clock())
        if (fatal && markerFile != null) {
            FatalErrorMarker.record(markerFile, session, "${error.javaClass.name}: ${error.message.orEmpty()}")
        }
        errorDispatcher.enqueue(report)
        // Errors are high-value: attempt delivery right away instead of waiting for the next tick.
        runner.execute { errorDispatcher.flush() }
    }

    /** Sends everything that waits, on the calling thread. */
    fun flushNow() {
        eventDispatcher.flush()
        errorDispatcher.flush()
    }

    /** Sends everything that waits, on the SDK's own thread. */
    fun flushAsync() {
        runner.execute { flushNow() }
    }

    @Synchronized
    fun startPolling() {
        stopTimer()
        timer = runner.repeat(flushIntervalMillis) { flushNow() }
    }

    @Synchronized
    fun stopPolling() {
        stopTimer()
        flushAsync()
    }

    private fun stopTimer() {
        timer?.close()
        timer = null
    }

    fun shutdown() {
        stopTimer()
        runner.shutdown()
    }

    private fun evaluateSession(): String = synchronized(sessionLock) {
        val now = clock()
        if (now - lastTouched > SESSION_TIMEOUT_MILLIS) sessionId = newSessionId(now)
        lastTouched = now
        sessionId
    }

    companion object {
        const val SDK_VERSION = "metriowl-kotlin@0.1.0"

        /** A session expires after one hour of inactivity. */
        val SESSION_TIMEOUT_MILLIS: Long = TimeUnit.HOURS.toMillis(1)

        /** Epoch seconds times 10^8 plus a random number: digits only, like the Swift SDK. */
        fun newSessionId(nowMillis: Long): String = (nowMillis / 1000 * 100_000_000L + Random.nextLong(0, 100_000_000L)).toString()
    }
}

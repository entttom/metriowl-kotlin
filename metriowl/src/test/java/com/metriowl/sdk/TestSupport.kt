package com.metriowl.sdk

import java.io.File
import java.io.IOException
import java.nio.file.Files

internal class FakePoster(private val handler: (url: String, headers: Map<String, String>, body: String, index: Int) -> HttpPoster.Result) : HttpPoster {
    class Call(val url: String, val headers: Map<String, String>, val body: String)

    val calls = ArrayList<Call>()

    override fun post(url: String, headers: Map<String, String>, body: String): HttpPoster.Result {
        val index = calls.size
        calls.add(Call(url, headers, body))
        return handler(url, headers, body, index)
    }

    companion object {
        fun status(code: Int) = FakePoster { _, _, _, _ -> HttpPoster.Result(code, "") }
        fun offline() = FakePoster { _, _, _, _ -> throw IOException("offline") }
    }
}

internal class InlineRunner : BackgroundRunner {
    var repeating: Runnable? = null
    var period: Long = 0

    override fun execute(task: Runnable) = task.run()

    override fun repeat(periodMillis: Long, task: Runnable): AutoCloseable {
        repeating = task
        period = periodMillis
        return AutoCloseable { repeating = null }
    }

    override fun shutdown() = Unit
}

internal fun tempDir(): File = Files.createTempDirectory("metriowl-test").toFile().also { it.deleteOnExit() }

internal fun testEnv() = EnvironmentInfo(
    isDebug = false, osName = "Android", osVersion = "16", locale = "de",
    appVersion = "2.4.1", appBuildNumber = "7", deviceModel = "Pixel 9"
)

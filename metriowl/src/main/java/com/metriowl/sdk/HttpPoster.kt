package com.metriowl.sdk

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Sends one JSON body. The default talks to the network, tests inject a fake. */
internal fun interface HttpPoster {
    /** Returns the HTTP status code. Throws [IOException] when there was no answer. */
    @Throws(IOException::class)
    fun post(url: String, headers: Map<String, String>, body: String): Result

    class Result(val status: Int, val text: String)
}

internal class UrlConnectionPoster : HttpPoster {
    override fun post(url: String, headers: Map<String, String>, body: String): HttpPoster.Result {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.useCaches = false
            headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val text = try {
                stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            } catch (_: IOException) {
                ""
            }
            return HttpPoster.Result(status, text)
        } finally {
            connection.disconnect()
        }
    }
}

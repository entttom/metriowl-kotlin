package com.metriowl.sdk.support

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.TreeMap

/** A request of the support protocol. Header names are case-insensitive. */
class HttpRequest(
    val method: String,
    val url: String,
    headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null
) {
    val headers: Map<String, String> = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER).also { it.putAll(headers) }

    fun header(name: String): String? = headers[name]

    /** The path of the URL without host and query. */
    val path: String get() = URL(url).path

    override fun toString(): String = "$method $url"
}

/** An answer of the server. Header names are case-insensitive. */
class HttpResponse(val status: Int, headers: Map<String, String> = emptyMap(), val body: ByteArray = ByteArray(0)) {
    val headers: Map<String, String> = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER).also { it.putAll(headers) }

    fun header(name: String): String? = headers[name]
}

/** Sends a request. The default talks to the network; tests inject a fake. */
interface HttpTransport {
    /** Throws [SupportError.Transport] when there was no answer. */
    suspend fun send(request: HttpRequest): HttpResponse
}

/** `HttpURLConnection` without cookies and cache: answers carry `Cache-Control: no-store`. */
class UrlConnectionTransport(
    private val connectTimeoutMillis: Int = 15_000,
    private val readTimeoutMillis: Int = 30_000
) : HttpTransport {
    override suspend fun send(request: HttpRequest): HttpResponse = withContext(Dispatchers.IO) {
        val connection = try {
            URL(request.url).openConnection() as HttpURLConnection
        } catch (error: IOException) {
            throw SupportError.Transport(error.message ?: "Connection failed", error)
        }
        try {
            connection.requestMethod = request.method
            connection.connectTimeout = connectTimeoutMillis
            connection.readTimeout = readTimeoutMillis
            connection.useCaches = false
            connection.instanceFollowRedirects = false
            request.headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            request.body?.let { body ->
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val data = try {
                stream?.use { it.readBytes() } ?: ByteArray(0)
            } catch (_: IOException) {
                ByteArray(0)
            }
            val headers = HashMap<String, String>()
            connection.headerFields.forEach { (name, values) ->
                if (name != null && values.isNotEmpty()) headers[name] = values.first()
            }
            HttpResponse(status, headers, data)
        } catch (error: IOException) {
            throw SupportError.Transport(error.message ?: "Connection failed", error)
        } finally {
            connection.disconnect()
        }
    }
}

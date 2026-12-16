package app.plowmap.driver.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** A non-2xx answer from the server. */
class ApiException(val status: Int, message: String) : Exception(message) {
    val isUnauthorized: Boolean get() = status == 401
}

/** The configured server address is not a usable URL. */
class InvalidServerUrlException(url: String) : IllegalArgumentException("Invalid server address: $url")

/**
 * Client for the Plowmap driver API (`docs/api.md`, section 1). All calls run on
 * [Dispatchers.IO] and throw [java.io.IOException] for network failures, [ApiException] for
 * non-2xx answers and [SerializationException] for malformed bodies.
 */
class PlowmapApi(
    private val client: OkHttpClient,
    private val userAgent: String,
    private val json: Json = PlowmapJson,
) {

    suspend fun trucks(serverUrl: String): TrucksResponse {
        val body = execute(request(serverUrl, "api/driver/trucks", token = null).get().build())
        return json.decodeFromString(TrucksResponse.serializer(), body)
    }

    suspend fun login(serverUrl: String, truckId: Long, pin: String): LoginResponse {
        val payload = json.encodeToString(LoginRequest.serializer(), LoginRequest(truckId, pin))
        val body = execute(
            request(serverUrl, "api/driver/login", token = null)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build(),
        )
        return json.decodeFromString(LoginResponse.serializer(), body)
    }

    /** The raw route JSON, so it can be cached as received. Parse it with [parseRoute]. */
    suspend fun routeJson(serverUrl: String, token: String): String =
        execute(request(serverUrl, "api/driver/route", token).get().build())

    fun parseRoute(raw: String): RouteResponse = json.decodeFromString(RouteResponse.serializer(), raw)

    /** The town's streets as a raw GeoJSON FeatureCollection. */
    suspend fun streetsJson(serverUrl: String, token: String): String =
        execute(request(serverUrl, "api/driver/streets", token).get().build())

    /**
     * Sends a batch of breadcrumbs. Any 2xx counts as delivered; the summary is null if the
     * server's answer could not be read.
     */
    suspend fun postPositions(serverUrl: String, token: String, points: List<PositionPoint>): PositionsResponse? {
        val payload = json.encodeToString(PositionsRequest.serializer(), PositionsRequest(points))
        val body = execute(
            request(serverUrl, "api/driver/positions", token)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build(),
        )
        // SerializationException is an IllegalArgumentException.
        return try {
            json.decodeFromString(PositionsResponse.serializer(), body)
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun request(serverUrl: String, path: String, token: String?): Request.Builder {
        val builder = Request.Builder()
            .url(endpoint(serverUrl, path))
            .header("Accept", "application/json")
            .header("User-Agent", userAgent)
        if (token != null) builder.header("Authorization", "Bearer $token")
        return builder
    }

    private suspend fun execute(request: Request): String = withContext(Dispatchers.IO) {
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw ApiException(response.code, errorMessage(body) ?: "HTTP ${response.code}")
            }
            body
        }
    }

    private fun errorMessage(body: String): String? = try {
        json.decodeFromString(ErrorDto.serializer(), body).message?.takeIf { it.isNotBlank() }
    } catch (e: IllegalArgumentException) {
        null
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        /** Builds the URL of [path] under the server address, keeping any path prefix. */
        fun endpoint(serverUrl: String, path: String): HttpUrl {
            val base = normalizeServerUrl(serverUrl).toHttpUrlOrNull()
                ?: throw InvalidServerUrlException(serverUrl)
            return base.newBuilder().addPathSegments(path).build()
        }

        /**
         * Cleans up a typed server address: trims it, drops trailing slashes and adds a scheme
         * when missing (`http://` for LAN addresses and explicit ports, else `https://`).
         */
        fun normalizeServerUrl(input: String): String {
            val cleaned = input.trim()
            if (cleaned.contains("://")) return cleaned.trimEnd('/')
            val trimmed = cleaned.trimEnd('/')
            if (trimmed.isEmpty()) return trimmed
            val host = trimmed.substringBefore('/').substringBefore(':')
            val hasPort = trimmed.substringBefore('/').contains(':')
            val local = host == "localhost" ||
                host.endsWith(".local") ||
                host.all { it.isDigit() || it == '.' } ||
                !host.contains('.')
            return if (local || hasPort) "http://$trimmed" else "https://$trimmed"
        }
    }
}

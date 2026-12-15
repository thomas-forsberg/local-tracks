package no.thomasforsberg.localtracks.trails

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import no.thomasforsberg.localtracks.maps.TileId

class TrailDownloadException(message: String) : Exception(message)

// Identifies the app (not the user). A failed request gets two more tries; after that the user sees it
// failed and can try again.
fun trailHttpClient(engine: HttpClientEngine, retryBaseDelayMillis: Long = 2_000): HttpClient = HttpClient(engine) {
    expectSuccess = false
    install(HttpTimeout) {
        requestTimeoutMillis = 30_000
    }
    install(HttpRequestRetry) {
        retryIf(maxRetries = 2) { _, response -> response.status.value in setOf(429, 502, 503, 504) }
        retryOnException(maxRetries = 2, retryOnTimeout = true)
        exponentialDelay(baseDelayMs = retryBaseDelayMillis)
    }
    defaultRequest {
        header(HttpHeaders.UserAgent, "Sporlos/1 github.com/thomas-forsberg/local-tracks")
    }
}

// Trail files built from OpenStreetMap (ODbL) and published as static files, one per square.
class TrailFiles(
    private val client: HttpClient,
    private val baseUrl: String = DEFAULT_URL,
) : TrailSource {
    // For Swift, where Kotlin default arguments aren't available.
    constructor(client: HttpClient) : this(client, DEFAULT_URL)

    override val attribution = "© OpenStreetMap contributors"

    private val indexLock = Mutex()
    private var indexFound = false

    override suspend fun ways(squares: List<TileId>): List<OsmWay> {
        // Squares without trails have no file; the index tells that apart from files not being there at all.
        indexLock.withLock {
            if (!indexFound) {
                val index = client.get("$baseUrl/${TrailPack.INDEX_PATH}")
                if (!index.status.isSuccess()) throw TrailDownloadException("Trail files: HTTP ${index.status.value}")
                indexFound = true
            }
        }
        return coroutineScope { squares.map { async { square(it) } }.awaitAll() }.flatten().distinctBy { it.id }
    }

    private suspend fun square(square: TileId): List<OsmWay> {
        val response = client.get("$baseUrl/${TrailPack.path(square)}")
        return when {
            response.status == HttpStatusCode.NotFound -> emptyList()
            !response.status.isSuccess() -> throw TrailDownloadException("Trail files: HTTP ${response.status.value}")
            else -> TrailPack.decode(response.body<ByteArray>())
        }
    }

    companion object {
        const val DEFAULT_URL = "https://thomas-forsberg.github.io/local-tracks/trails"
    }
}

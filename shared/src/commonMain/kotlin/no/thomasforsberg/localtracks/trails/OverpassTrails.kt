package no.thomasforsberg.localtracks.trails

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import no.thomasforsberg.localtracks.maps.BoundingBox
import no.thomasforsberg.localtracks.routes.GeoPoint

class TrailDownloadException(message: String) : Exception(message)

// Identifies the app (not the user), as the Overpass servers ask. A busy server gets two more tries;
// after that the user sees it failed and can try again, rather than waiting minutes.
fun trailHttpClient(engine: HttpClientEngine, retryBaseDelayMillis: Long = 5_000): HttpClient = HttpClient(engine) {
    expectSuccess = false
    install(HttpTimeout) {
        requestTimeoutMillis = 60_000
    }
    install(HttpRequestRetry) {
        // 429 and 502–504: the server is busy; it asks clients to wait and try again.
        retryIf(maxRetries = 2) { _, response -> response.status.value in setOf(429, 502, 503, 504) }
        retryOnException(maxRetries = 2, retryOnTimeout = true)
        exponentialDelay(baseDelayMs = retryBaseDelayMillis)
    }
    defaultRequest {
        header(HttpHeaders.UserAgent, "Sporlos/1 github.com/thomas-forsberg/local-tracks")
    }
}

// OpenStreetMap data through the Overpass API, a read-only query service run by volunteers (ODbL data).
class OverpassTrails(
    private val client: HttpClient,
    private val endpoint: String = "https://overpass-api.de/api/interpreter",
) : TrailSource {
    // For Swift, where Kotlin default arguments aren't available.
    constructor(client: HttpClient) : this(client, "https://overpass-api.de/api/interpreter")

    override val attribution = "© OpenStreetMap contributors"

    override suspend fun ways(bounds: BoundingBox): List<OsmWay> {
        val response = client.submitForm(endpoint, parameters { append("data", query(bounds)) })
        if (!response.status.isSuccess()) throw TrailDownloadException("Overpass: HTTP ${response.status.value}")
        return parse(response.bodyAsText())
    }

    companion object {
        internal fun query(bounds: BoundingBox): String {
            val box = with(bounds) { "$south,$west,$north,$east" }
            val open = """["access"!~"^(private|no)$"]"""
            return """
                [out:json][timeout:50];
                (
                  way["highway"~"^(path|track|bridleway)$"]$open($box);
                  way["highway"="footway"]["footway"!~"^(sidewalk|crossing)$"]$open($box);
                );
                out body geom qt;
            """.trimIndent()
        }

        internal fun parse(json: String): List<OsmWay> {
            val root = Json.parseToJsonElement(json).jsonObject
            // A query that ran out of time or memory still answers 200, with a remark and partial data.
            root["remark"]?.jsonPrimitive?.contentOrNull?.let { remark ->
                if ("error" in remark.lowercase()) throw TrailDownloadException("Overpass: $remark")
            }
            return root["elements"]?.jsonArray.orEmpty().mapNotNull { element ->
                val way = element.jsonObject
                if (way.text("type") != "way") return@mapNotNull null
                val tags = way["tags"]?.jsonObject ?: return@mapNotNull null
                val kind = when (tags.text("highway")) {
                    "path" -> TrailKind.PATH
                    "track" -> TrailKind.TRACK
                    "footway" -> TrailKind.FOOTWAY
                    "bridleway" -> TrailKind.BRIDLEWAY
                    else -> return@mapNotNull null
                }
                val nodes = way["nodes"]?.jsonArray.orEmpty().map { it.jsonPrimitive.long }
                val points = way["geometry"]?.jsonArray.orEmpty().map {
                    val point = it.jsonObject
                    GeoPoint(point.getValue("lat").jsonPrimitive.double, point.getValue("lon").jsonPrimitive.double)
                }
                if (points.size < 2 || nodes.size != points.size) return@mapNotNull null
                OsmWay(
                    id = way.getValue("id").jsonPrimitive.long,
                    kind = kind,
                    name = tags.text("name"),
                    sacScale = tags.text("sac_scale"),
                    mtbScale = tags.text("mtb:scale"),
                    surface = tags.text("surface"),
                    bicycle = tags.text("bicycle"),
                    nodes = nodes,
                    points = points,
                )
            }
        }

        private fun JsonObject.text(name: String): String? = get(name)?.jsonPrimitive?.contentOrNull
    }
}

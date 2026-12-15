package no.thomasforsberg.localtracks.trails

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import no.thomasforsberg.localtracks.maps.REGION_GRID_ZOOM
import no.thomasforsberg.localtracks.maps.TileId
import no.thomasforsberg.localtracks.routes.GeoPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TrailFilesTest {
    private val path = OsmWay(
        101, TrailKind.PATH, "Blåstien", "hiking", "2+", "ground", "yes", listOf(1, 2, 3),
        listOf(GeoPoint(59.95, 10.70), GeoPoint(59.951, 10.701), GeoPoint(59.952, 10.7012345)),
    )
    private val road = OsmWay(
        102, TrailKind.TRACK, null, null, null, null, null, listOf(3, 4),
        listOf(GeoPoint(59.952, 10.7012345), GeoPoint(59.953, 10.703)),
    )
    private val first = TrailPack.squaresOf(path.points).first()
    private val second = TileId(REGION_GRID_ZOOM, first.x + 1, first.y)
    private val requests = mutableListOf<HttpRequestData>()

    private fun files(index: HttpStatusCode = HttpStatusCode.OK, squareStatus: HttpStatusCode = HttpStatusCode.OK) = TrailFiles(
        trailHttpClient(
            MockEngine { request ->
                requests += request
                val url = request.url.toString()
                when {
                    url.endsWith("index.json") -> respond("{}", index)
                    url.endsWith(TrailPack.path(first)) -> respond(ByteReadChannel(TrailPack.encode(listOf(road, path))), squareStatus)
                    url.endsWith(TrailPack.path(second)) -> respond(ByteReadChannel(TrailPack.encode(listOf(road))), squareStatus)
                    else -> respond("Not found", HttpStatusCode.NotFound)
                }
            },
            retryBaseDelayMillis = 1,
        ),
        "https://example.org/trails",
    )

    @Test
    fun aFileKeepsEverythingAboutTheTrails() {
        assertEquals(listOf(path, road), TrailPack.decode(TrailPack.encode(listOf(road, path))))
        assertEquals(emptyList(), TrailPack.decode(TrailPack.encode(emptyList())))
    }

    @Test
    fun readsEachSquaresFileOnceAndATrailOnce() = runTest {
        val empty = TileId(REGION_GRID_ZOOM, first.x, first.y + 1)
        val source = files()

        assertEquals(listOf(path, road), source.ways(listOf(first, second, empty)).sortedBy { it.id })
        assertEquals(listOf(road), source.ways(listOf(second)))
        assertEquals(1, requests.count { it.url.toString().endsWith("index.json") })
        assertEquals("https://example.org/trails/v1/11/${first.x}/${first.y}.bin", requests[1].url.toString())
        assertEquals("Sporlos/1 github.com/thomas-forsberg/local-tracks", requests[1].headers[HttpHeaders.UserAgent])
    }

    @Test
    fun failsWhenTheFilesAreMissingOrBroken() = runTest {
        assertFailsWith<TrailDownloadException> { files(index = HttpStatusCode.NotFound).ways(listOf(first)) }
        assertFailsWith<TrailDownloadException> { files(squareStatus = HttpStatusCode.InternalServerError).ways(listOf(first)) }
        assertFailsWith<TrailDownloadException> { TrailPack.decode("<html>".encodeToByteArray()) }
        assertFailsWith<TrailDownloadException> { TrailPack.decode(TrailPack.encode(listOf(path)).copyOf(20)) }
    }

    @Test
    fun aTrailIsInEverySquareItPassesThrough() {
        val west = WebMercatorPoint(first.x + 0.9, first.y + 0.5)
        // Straight across the corner of the square to the south-east, without a point in it.
        val across = listOf(west, WebMercatorPoint(first.x + 1.5, first.y + 1.05))
        val squares = TrailPack.squaresOf(across)
        assertTrue(TileId(REGION_GRID_ZOOM, first.x + 1, first.y) in squares || TileId(REGION_GRID_ZOOM, first.x, first.y + 1) in squares)
        assertTrue(first in squares)
        assertTrue(TileId(REGION_GRID_ZOOM, first.x + 1, first.y + 1) in squares)
    }

    @Test
    fun sidewalksCrossingsAndPrivateWaysAreNotTrails() {
        val points = path.points
        val nodes = path.nodes
        assertEquals(path, OsmTrails.way(101, mapOf("highway" to "path", "name" to "Blåstien", "sac_scale" to "hiking", "mtb:scale" to "2+", "surface" to "ground", "bicycle" to "yes"), nodes, points))
        assertEquals(TrailKind.FOOTWAY, OsmTrails.way(1, mapOf("highway" to "footway"), nodes, points)?.kind)
        assertEquals(null, OsmTrails.way(1, mapOf("highway" to "footway", "footway" to "sidewalk"), nodes, points))
        assertEquals(null, OsmTrails.way(1, mapOf("highway" to "path", "access" to "private"), nodes, points))
        assertEquals(null, OsmTrails.way(1, mapOf("highway" to "residential"), nodes, points))
        assertEquals(null, OsmTrails.way(1, mapOf("highway" to "path"), nodes.take(1), points.take(1)))
    }

    private fun WebMercatorPoint(x: Double, y: Double) = GeoPoint(
        latitude = kotlin.math.atan(kotlin.math.sinh(kotlin.math.PI * (1 - 2 * y / (1 shl REGION_GRID_ZOOM)))) * 180 / kotlin.math.PI,
        longitude = x / (1 shl REGION_GRID_ZOOM) * 360 - 180,
    )
}

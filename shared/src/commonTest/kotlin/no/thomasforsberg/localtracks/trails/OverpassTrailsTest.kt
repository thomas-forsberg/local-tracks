package no.thomasforsberg.localtracks.trails

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import no.thomasforsberg.localtracks.maps.BoundingBox
import no.thomasforsberg.localtracks.routes.GeoPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OverpassTrailsTest {
    // Trimmed from a real response: a graded path, a forest road, and a node (ignored).
    private val json = """
        {"version":0.6,"generator":"Overpass API","elements":[
          {"type":"way","id":101,"bounds":{},"nodes":[1,2,3],
           "geometry":[{"lat":59.95,"lon":10.70},{"lat":59.951,"lon":10.701},{"lat":59.952,"lon":10.701}],
           "tags":{"highway":"path","name":"Blåstien","mtb:scale":"2+","sac_scale":"hiking","surface":"ground","bicycle":"yes"}},
          {"type":"way","id":102,"nodes":[3,4],
           "geometry":[{"lat":59.952,"lon":10.701},{"lat":59.953,"lon":10.703}],
           "tags":{"highway":"track","tracktype":"grade2"}},
          {"type":"node","id":5,"lat":59.9,"lon":10.7}
        ]}
    """.trimIndent()

    private val requests = mutableListOf<HttpRequestData>()

    private fun overpass(body: String = json, status: HttpStatusCode = HttpStatusCode.OK) = OverpassTrails(
        trailHttpClient(
            MockEngine { request ->
                requests += request
                respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
            },
            retryBaseDelayMillis = 1,
        ),
    )

    @Test
    fun readsTrailsWithTheirTags() = runTest {
        val ways = overpass().ways(BoundingBox(west = 10.6, south = 59.9, east = 10.8, north = 60.0))

        assertEquals(
            OsmWay(
                101, TrailKind.PATH, "Blåstien", "hiking", "2+", "ground", "yes", listOf(1, 2, 3),
                listOf(GeoPoint(59.95, 10.70), GeoPoint(59.951, 10.701), GeoPoint(59.952, 10.701)),
            ),
            ways[0],
        )
        assertEquals(TrailKind.TRACK, ways[1].kind)
        assertEquals(2, ways.size)
    }

    @Test
    fun asksForTheBoxAsAFormWithoutPersonalDetails() = runTest {
        overpass().ways(BoundingBox(west = 10.6, south = 59.9, east = 10.8, north = 60.0))

        val request = requests.single()
        val query = (request.body as FormDataContent).formData["data"].orEmpty()
        assertTrue("(59.9,10.6,60.0,10.8)" in query, query)
        assertTrue("sidewalk" in query, "sidewalks are left out")
        assertEquals("Sporlos/1 github.com/thomas-forsberg/local-tracks", request.headers[HttpHeaders.UserAgent])
    }

    @Test
    fun failsOnAnErrorOrAQueryThatRanOut() = runTest {
        assertFailsWith<TrailDownloadException> { overpass(status = HttpStatusCode.BadRequest).ways(BoundingBox(0.0, 0.0, 1.0, 1.0)) }
        val partial = """{"elements":[],"remark":"runtime error: Query timed out in \"query\" at line 3 after 150 seconds."}"""
        assertFailsWith<TrailDownloadException> { overpass(partial).ways(BoundingBox(0.0, 0.0, 1.0, 1.0)) }
    }
}

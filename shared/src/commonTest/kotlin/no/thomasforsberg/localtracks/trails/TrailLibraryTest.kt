package no.thomasforsberg.localtracks.trails

import kotlinx.coroutines.test.runTest
import no.thomasforsberg.localtracks.auto.AutoRecordStore
import no.thomasforsberg.localtracks.auto.HomeLocation
import no.thomasforsberg.localtracks.geo.distanceMeters
import no.thomasforsberg.localtracks.maps.BoundingBox
import no.thomasforsberg.localtracks.maps.TileId
import no.thomasforsberg.localtracks.maps.TileArea
import no.thomasforsberg.localtracks.maps.DEFAULT_REGION_MAX_ZOOM
import no.thomasforsberg.localtracks.maps.MapRegion
import no.thomasforsberg.localtracks.maps.MapRegionKind
import no.thomasforsberg.localtracks.maps.MapRegionRepository
import no.thomasforsberg.localtracks.maps.RegionSpec
import no.thomasforsberg.localtracks.recording.RecordedPoint
import no.thomasforsberg.localtracks.recording.Sport
import no.thomasforsberg.localtracks.recording.TestClock
import no.thomasforsberg.localtracks.routes.GeoPoint
import no.thomasforsberg.localtracks.routes.lengthMeters
import no.thomasforsberg.localtracks.storage.ActivityRepository
import no.thomasforsberg.localtracks.storage.ActivityTotals
import no.thomasforsberg.localtracks.storage.createTestDatabase
import no.thomasforsberg.localtracks.track.TrackPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class TrailLibraryTest {
    private val database = createTestDatabase()
    private val activities = ActivityRepository(database)
    private val regions = MapRegionRepository(database)
    private val clock = TestClock(Instant.parse("2026-12-13T10:00:00Z"))
    private val source = FakeSource()
    // The test trails are short; real ones are judged as networks of at least 3 km.
    private val library = TrailLibrary(database, activities, source, clock, minNetworkMeters = 150.0)

    // Two trails ~400 m long side by side, 200 m apart, joined at the top by a short unnamed connector,
    // and a named trail in two ways.
    private val west = (0..4).map { GeoPoint(59.95 + it * 0.0009, 10.700) }
    private val east = (0..4).map { GeoPoint(59.95 + it * 0.0009, 10.7036) }
    private val road = (0..4).map { GeoPoint(59.95, 10.705 + it * 0.0018) }

    private fun area(box: BoundingBox = BoundingBox(10.69, 59.94, 10.72, 59.96)): MapRegion =
        regions.create(MapRegionKind.AREA, "Test", RegionSpec.forSelection(box, DEFAULT_REGION_MAX_ZOOM), clock.now())

    private fun osm(id: Long, points: List<GeoPoint>, name: String? = null, kind: TrailKind = TrailKind.PATH, nodes: List<Long>? = null, mtb: String? = null) =
        OsmWay(id, kind, name, null, mtb, null, null, nodes ?: points.indices.map { id * 100 + it }, points)

    private fun record(line: List<GeoPoint>, day: Int, segments: List<Int>? = null): Long {
        val startedAt = clock.now() - 30.days + day.days
        val id = activities.startActivity(Sport.HIKING, startedAt)
        val points = line.mapIndexed { i, p -> RecordedPoint(segments?.get(i) ?: 0, TrackPoint(p.latitude, p.longitude, null, startedAt)) }
        val totals = ActivityTotals(10.minutes, line.lengthMeters(), points.size, movingTime = 10.minutes)
        activities.appendPoints(id, 0, points, totals)
        activities.finishActivity(id, startedAt + 10.minutes, totals)
        return id
    }

    private fun walk(line: List<GeoPoint>) = line.zipWithNext { a, b ->
        (0 until 10).map { GeoPoint(a.latitude + (b.latitude - a.latitude) * it / 10, a.longitude + (b.longitude - a.longitude) * it / 10) }
    }.flatten() + line.last()

    @Test
    fun downloadsAnAreaOnceAndAgainAfterAMonth() = runTest {
        source.ways = listOf(osm(1, west), osm(2, east))
        val region = area()
        assertTrue(library.needsDownload(region))
        assertFalse(library.hasTrails(region))

        library.download(region)
        assertEquals(1, source.requests.size, "the area's squares fit in one block")
        assertTrue(library.hasTrails(region))
        assertFalse(library.needsDownload(region))
        library.download(region)
        assertEquals(1, source.requests.size)

        clock.advanceBy(31.days)
        assertTrue(library.needsDownload(region))
        assertTrue(library.hasTrails(region))
    }

    @Test
    fun theOverviewHasNoTrails() {
        val overview = regions.create(MapRegionKind.OVERVIEW, "Norge", RegionSpec.NORWAY_OVERVIEW, clock.now())
        assertFalse(library.needsDownload(overview))
        assertFalse(library.hasTrails(overview))
    }

    @Test
    fun activitiesCoverTrailsWhicheverArrivesFirst() = runTest {
        record(walk(west), day = 1)
        source.ways = listOf(osm(1, west), osm(2, east))
        library.download(area())

        library.matchNewActivities()
        val stretches = library.networks(TrailFilter(), near = null).associateBy { it.id }
        assertTrue(stretches.getValue(1).isExplored)
        assertEquals(0.0, stretches.getValue(2).coveredShare)

        // A walk after the trails arrived.
        record(walk(east.take(3)), day = 2)
        assertEquals(1, library.matchNewActivities())
        assertEquals(0.5, library.networks(TrailFilter(), near = null).single { it.id == 2L }.coveredShare, 0.1)
        assertEquals(0, library.matchNewActivities(), "nothing new")
    }

    @Test
    fun aCarTripDoesNotCount() = runTest {
        val id = record(walk(west), day = 1)
        activities.setSuspectedCar(id, true)
        source.ways = listOf(osm(1, west))
        library.download(area())

        library.matchNewActivities()
        assertEquals(0.0, library.networks(TrailFilter(), near = null).single().coveredShare)
    }

    @Test
    fun deletingAnActivityTakesItsCoverageAway() = runTest {
        val first = record(walk(west), day = 1)
        record(walk(east), day = 2)
        source.ways = listOf(osm(1, west), osm(2, east))
        library.download(area())
        library.matchNewActivities()

        activities.delete(first)
        library.matchNewActivities()
        val shares = library.networks(TrailFilter(), near = null).associate { it.id to it.coveredShare }
        assertEquals(mapOf(1L to 0.0, 2L to 1.0), shares)
    }

    @Test
    fun aRedrawnTrailIsMatchedAgainButAnUnchangedOneKeepsItsCoverage() = runTest {
        record(walk(west), day = 1)
        source.ways = listOf(osm(1, west), osm(2, east))
        val region = area()
        library.download(region)
        library.matchNewActivities()

        // A month later: way 1 got a new name, way 2 was moved onto the walked line.
        clock.advanceBy(31.days)
        source.ways = listOf(osm(1, west, name = "Vestre sti"), osm(2, west.map { GeoPoint(it.latitude, it.longitude + 0.00005) }))
        library.download(region)
        library.matchNewActivities()

        val stretches = library.networks(TrailFilter(), near = null)
        assertEquals("Vestre sti", stretches.single { it.id == 1L }.name)
        assertTrue(stretches.all { it.isExplored })
    }

    @Test
    fun waysSharingANodeAreOneNetworkNamedByItsLongestNamedTrail() {
        // a–b meet at node 10, b–c–d at node 20; e, f and g meet at node 34; h touches nothing.
        val a = TrailCoverageTest.way(west.take(3), id = 1).copy(nodes = listOf(1, 2, 10))
        val b = TrailCoverageTest.way(west.drop(2), id = 2).copy(nodes = listOf(10, 3, 20))
        val c = TrailCoverageTest.way(east, id = 3).copy(nodes = listOf(20, 4, 5, 6, 7))
        val d = TrailCoverageTest.way(road, id = 4).copy(nodes = listOf(8, 9, 20, 11, 12))
        val e = TrailCoverageTest.way(road.take(2), id = 5, name = "Kyststien").copy(nodes = listOf(30, 34))
        val f = TrailCoverageTest.way(road, id = 6, name = "Blåløypa").copy(nodes = listOf(34, 35, 36, 37, 38))
        val g = TrailCoverageTest.way(road.take(2), id = 7, name = "Kyststien").copy(nodes = listOf(34, 40))
        val h = TrailCoverageTest.way(road, id = 8).copy(nodes = listOf(50, 51, 52, 53, 54))

        val groups = TrailLibrary.group(listOf(a, b, c, d, e, f, g, h)).map { group -> group.map { it.osmId }.sorted() }.sortedBy { it.first() }
        assertEquals(listOf(listOf(1L, 2L, 3L, 4L), listOf(5L, 6L, 7L), listOf(8L)), groups)
    }

    @Test
    fun networksShorterThan3KmAreLeftOut() = runTest {
        // ~3.2 km and ~400 m, apart.
        val long = (0..36).map { GeoPoint(59.95 + it * 0.0009, 10.710) }
        source.ways = listOf(osm(1, long, name = "Langstien"), osm(2, west))
        val strict = TrailLibrary(database, activities, source, clock)
        strict.download(area(BoundingBox(10.69, 59.94, 10.72, 59.99)))

        val networks = strict.networks(TrailFilter(), near = null)
        assertEquals(listOf(1L), networks.map { it.id })
        assertEquals("Langstien", networks.single().name)
        assertEquals(setOf(1L), strict.lines(TrailFilter()).map { it.osmId }.toSet())
    }

    @Test
    fun nearestFirstWhenAPositionIsGiven() = runTest {
        source.ways = listOf(osm(1, west), osm(2, east))
        library.download(area())

        val nearEast = GeoPoint(59.951, 10.7040)
        val stretches = library.networks(TrailFilter(), near = nearEast)
        assertEquals(listOf(2L, 1L), stretches.map { it.id })
        assertTrue(stretches[0].distanceMeters!! < 30)
    }

    @Test
    fun filtersForBikesAndForestRoads() = runTest {
        source.ways = listOf(osm(1, west, mtb = "1"), osm(2, east, mtb = "4"), osm(3, road, kind = TrailKind.TRACK))
        library.download(area(BoundingBox(10.69, 59.94, 10.72, 59.96)))

        suspend fun ids(filter: TrailFilter) = library.networks(filter, near = null).map { it.id }.sorted()
        assertEquals(listOf(1L, 2L, 3L), ids(TrailFilter()))
        assertEquals(listOf(1L, 2L), ids(TrailFilter(includeForestRoads = false)))
        assertEquals(listOf(1L, 3L), ids(TrailFilter(use = TrailUse.BIKE, maxMtbScale = 2)))
    }

    @Test
    fun scoreForAnAreaAndLinesSplitByCoverage() = runTest {
        record(walk(west), day = 1)
        source.ways = listOf(osm(1, west), osm(2, east))
        val region = area()
        library.download(region)
        library.matchNewActivities()

        val score = library.score(TrailFilter())
        assertEquals(0.5, score.share, 0.02)
        val lines = library.lines(TrailFilter())
        assertEquals(mapOf(1L to true, 2L to false), lines.associate { it.osmId to it.covered })
    }

    @Test
    fun withAHomeOnlyTrailsWithin25KmAreFetchedNearestFirstAndShown() = runTest {
        AutoRecordStore(database).setHome(HomeLocation(59.95, 10.70))
        // ~50 km north-east of home.
        val far = (0..4).map { GeoPoint(60.30 + it * 0.0009, 11.30) }
        source.ways = listOf(osm(1, west), osm(2, far))
        val region = area(BoundingBox(10.0, 59.6, 11.5, 60.4))

        val requests = library.pendingRequests(listOf(region))
        assertTrue(library.downloadNext(listOf(region)))
        val first = source.requests.single()
        assertTrue(59.95 in first.south..first.north && 10.70 in first.west..first.east, "home's block first")
        library.download(region)
        assertEquals(requests, source.requests.size)
        assertFalse(library.downloadNext(listOf(region)))
        source.requests.forEach { box ->
            val corner = GeoPoint(59.95.coerceIn(box.south, box.north), 10.70.coerceIn(box.west, box.east))
            assertTrue(distanceMeters(59.95, 10.70, corner.latitude, corner.longitude) <= TrailLibrary.RADIUS_METERS)
        }

        assertEquals(listOf(1L), library.networks(TrailFilter(), near = null).map { it.id })
        assertTrue(library.networks(TrailFilter(), near = null).single().distanceMeters!! < 10, "from home without a position")
    }

    @Test
    fun trailsGoWhenNoAreaCoversThemAnyMore() = runTest {
        source.ways = listOf(osm(1, west))
        val region = area()
        library.download(region)
        assertTrue(library.hasAnyTrails())

        library.removeSquaresOutside(listOf(region))
        assertTrue(library.hasAnyTrails())
        library.removeSquaresOutside(emptyList())
        assertFalse(library.hasAnyTrails())
        assertFalse(library.hasTrails(region))
    }

    private class FakeSource : TrailSource {
        override val attribution = "test"
        var ways = emptyList<OsmWay>()
        val requests = mutableListOf<BoundingBox>()

        override suspend fun ways(squares: List<TileId>): List<OsmWay> {
            requests += TileArea(squares.first().zoom, squares.minOf { it.x }, squares.minOf { it.y }, squares.maxOf { it.x }, squares.maxOf { it.y }).bounds
            return ways.filter { way -> TrailPack.squaresOf(way.points).any { it in squares } }
        }
    }
}

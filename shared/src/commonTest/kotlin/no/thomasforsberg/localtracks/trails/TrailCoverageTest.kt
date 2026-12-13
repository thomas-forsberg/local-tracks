package no.thomasforsberg.localtracks.trails

import no.thomasforsberg.localtracks.geo.distanceMeters
import no.thomasforsberg.localtracks.routes.GeoPoint
import no.thomasforsberg.localtracks.routes.lengthMeters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TrailCoverageTest {
    // About 400 m due north, with a point every ~100 m.
    private val line = (0..4).map { GeoPoint(59.95 + it * 0.0009, 10.70) }

    @Test
    fun blobsRoundTrip() {
        val points = listOf(GeoPoint(59.9512345, 10.7012345), GeoPoint(-33.8688197, -151.2092955))
        val decoded = TrailCodec.decodePoints(TrailCodec.encodePoints(points))
        points.zip(decoded).forEach { (a, b) ->
            assertEquals(a.latitude, b.latitude, 1e-7)
            assertEquals(a.longitude, b.longitude, 1e-7)
        }
        val nodes = listOf(1L, 12_345_678_901L, Long.MAX_VALUE)
        assertEquals(nodes, TrailCodec.decodeNodes(TrailCodec.encodeNodes(nodes)))
    }

    @Test
    fun piecesAreAboutTwentyFiveMetresWithTheirMiddlesEvenlySpread() {
        val length = line.lengthMeters()
        val count = TrailCoverage.pieceCount(length)
        assertEquals(16, count)
        assertEquals(1, TrailCoverage.pieceCount(3.0))

        val middles = TrailCoverage.pieceMiddles(line, count)
        val first = middles.first()
        assertEquals(length / count / 2, distanceMeters(line[0].latitude, line[0].longitude, first.latitude, first.longitude), 0.5)
        middles.zipWithNext().forEach { (a, b) -> assertEquals(length / count, distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude), 0.5) }
    }

    @Test
    fun anActivityCoversThePiecesItWentAlongWithinTheCorridor() {
        val way = way(line)
        // Walked the first half, 12 m beside the trail (GPS and OSM are both a bit off).
        val walk = (0..20).map { GeoPoint(59.95 + it * 0.00009, 10.70 + 0.00021) }
        val covered = way.covered.copy()

        assertTrue(TrackIndex(listOf(walk)).cover(way, covered))
        assertEquals(0.5, covered.share, 0.07)
        assertTrue(covered[0])
        assertFalse(covered[covered.count - 1])

        val farAway = (0..20).map { GeoPoint(59.95 + it * 0.00009, 10.70 + 0.0006) } // ~33 m off
        assertFalse(TrackIndex(listOf(farAway)).cover(way, way.covered.copy()))
    }

    @Test
    fun theGapAcrossAPauseIsNotCovered() {
        val way = way(line)
        val covered = way.covered.copy()
        // Two short bits at either end, recorded as separate segments.
        TrackIndex(listOf(line.take(1) + GeoPoint(59.9502, 10.70), listOf(GeoPoint(59.9534, 10.70), line.last()))).cover(way, covered)

        assertTrue(covered.share < 0.3, "covered ${covered.share}")
    }

    @Test
    fun runsSplitTheLineWhereCoverageChanges() {
        val covered = PieceSet(4).apply { set(0); set(1) }
        val runs = TrailCoverage.runs(line, covered)

        assertEquals(listOf(true, false), runs.map { it.first })
        assertEquals(line.lengthMeters(), runs.sumOf { it.second.lengthMeters() }, 0.5)
        assertEquals(runs[0].second.last(), runs[1].second.first())
        assertEquals(listOf(false), TrailCoverage.runs(line, PieceSet(4)).map { it.first })
    }

    companion object {
        fun way(points: List<GeoPoint>, id: Long = 1, name: String? = null, kind: TrailKind = TrailKind.PATH): TrailWay {
            val length = points.lengthMeters()
            return TrailWay(
                id, kind, name, null, null, null, null, length,
                no.thomasforsberg.localtracks.maps.BoundingBox(
                    points.minOf { it.longitude }, points.minOf { it.latitude }, points.maxOf { it.longitude }, points.maxOf { it.latitude },
                ),
                points, points.indices.map { id * 100 + it }, PieceSet(TrailCoverage.pieceCount(length)),
            )
        }
    }
}

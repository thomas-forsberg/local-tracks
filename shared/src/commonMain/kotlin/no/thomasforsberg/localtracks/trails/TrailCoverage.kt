package no.thomasforsberg.localtracks.trails

import no.thomasforsberg.localtracks.geo.distanceMeters
import no.thomasforsberg.localtracks.routes.GeoPoint
import no.thomasforsberg.localtracks.routes.Plane
import no.thomasforsberg.localtracks.routes.resampled
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

// Which parts of a trail an activity went along. Each way is cut into equal pieces of about PIECE_METERS;
// a piece counts as covered when the activity passed within CORRIDOR_METERS of its middle. The corridor
// is wide because trails in OSM are often drawn 5–15 m off.
object TrailCoverage {
    const val PIECE_METERS = 25.0
    const val CORRIDOR_METERS = 20.0

    // A trail this much covered counts as explored.
    const val EXPLORED_SHARE = 0.8

    fun pieceCount(lengthMeters: Double): Int = max(1, (lengthMeters / PIECE_METERS).roundToInt())

    // The middle of each of `count` equal pieces along the line.
    fun pieceMiddles(points: List<GeoPoint>, count: Int): List<GeoPoint> {
        val steps = points.zipWithNext { a, b -> distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude) }
        val length = steps.sum()
        if (length == 0.0) return List(count) { points.first() }
        val result = ArrayList<GeoPoint>(count)
        var walked = 0.0
        var step = 0
        for (i in 0 until count) {
            val target = (i + 0.5) * length / count
            while (step < steps.size - 1 && walked + steps[step] < target) walked += steps[step++]
            val f = if (steps[step] == 0.0) 0.0 else ((target - walked) / steps[step]).coerceIn(0.0, 1.0)
            val a = points[step]
            val b = points[step + 1]
            result += GeoPoint(a.latitude + (b.latitude - a.latitude) * f, a.longitude + (b.longitude - a.longitude) * f)
        }
        return result
    }

    // The way split into runs of covered and uncovered pieces, for drawing: each run is a line.
    fun runs(points: List<GeoPoint>, covered: PieceSet): List<Pair<Boolean, List<GeoPoint>>> {
        val count = covered.count
        val steps = points.zipWithNext { a, b -> distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude) }
        val length = steps.sum()
        if (length == 0.0 || count <= 1) return listOf(covered[0] to points)
        // Cut points between pieces whose state differs.
        val cuts = (1 until count).filter { covered[it] != covered[it - 1] }.map { it * length / count }
        if (cuts.isEmpty()) return listOf(covered[0] to points)
        val result = mutableListOf<Pair<Boolean, List<GeoPoint>>>()
        var current = mutableListOf(points.first())
        var state = covered[0]
        var walked = 0.0
        var cut = 0
        for (s in steps.indices) {
            val a = points[s]
            val b = points[s + 1]
            while (cut < cuts.size && cuts[cut] <= walked + steps[s]) {
                val f = if (steps[s] == 0.0) 0.0 else (cuts[cut] - walked) / steps[s]
                val at = GeoPoint(a.latitude + (b.latitude - a.latitude) * f, a.longitude + (b.longitude - a.longitude) * f)
                current += at
                result += state to current
                current = mutableListOf(at)
                state = !state
                cut++
            }
            current += b
            walked += steps[s]
        }
        result += state to current
        return result.filter { it.second.size >= 2 }
    }
}

// An activity's track, for asking quickly whether a point is within the corridor of it. Each segment is
// filled in every few metres, so the gap between two GPS fixes counts too, but not the gap across a pause.
internal class TrackIndex(segments: List<List<GeoPoint>>) {
    private val plane = Plane(segments.firstOrNull()?.firstOrNull()?.latitude ?: 0.0)
    private val cell = TrailCoverage.CORRIDOR_METERS
    private val grid = HashMap<Long, MutableList<Pair<Double, Double>>>()

    init {
        for (segment in segments) {
            for (point in segment.resampled(FILL_METERS)) {
                val xy = plane.project(point)
                grid.getOrPut(key(cellOf(xy.x), cellOf(xy.y))) { mutableListOf() } += xy.x to xy.y
            }
        }
    }

    val isEmpty: Boolean get() = grid.isEmpty()

    fun isNear(point: GeoPoint): Boolean {
        val xy = plane.project(point)
        val cx = cellOf(xy.x)
        val cy = cellOf(xy.y)
        val limit = TrailCoverage.CORRIDOR_METERS * TrailCoverage.CORRIDOR_METERS
        for (dx in -1..1) for (dy in -1..1) {
            val nearby = grid[key(cx + dx, cy + dy)] ?: continue
            if (nearby.any { (x, y) -> (x - xy.x) * (x - xy.x) + (y - xy.y) * (y - xy.y) <= limit }) return true
        }
        return false
    }

    // Marks the pieces of the way this track passed; returns whether any changed.
    fun cover(way: TrailWay, covered: PieceSet): Boolean {
        var changed = false
        TrailCoverage.pieceMiddles(way.points, covered.count).forEachIndexed { i, middle ->
            if (!covered[i] && isNear(middle)) {
                covered.set(i)
                changed = true
            }
        }
        return changed
    }

    private fun cellOf(meters: Double) = floor(meters / cell).toInt()

    private fun key(x: Int, y: Int) = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)

    private companion object {
        const val FILL_METERS = 5.0
    }
}

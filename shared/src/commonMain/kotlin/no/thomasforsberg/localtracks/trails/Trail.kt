package no.thomasforsberg.localtracks.trails

import no.thomasforsberg.localtracks.maps.BoundingBox
import no.thomasforsberg.localtracks.maps.TileId
import no.thomasforsberg.localtracks.routes.GeoPoint

// The OSM highway types that count as trails. Sidewalks and crossings are left out when downloading.
enum class TrailKind { PATH, TRACK, FOOTWAY, BRIDLEWAY }

// A way as it comes from OpenStreetMap.
data class OsmWay(
    val id: Long,
    val kind: TrailKind,
    val name: String?,
    val sacScale: String?,
    val mtbScale: String?,
    val surface: String?,
    val bicycle: String?,
    // One node id per point.
    val nodes: List<Long>,
    val points: List<GeoPoint>,
)

// Where trails come from.
interface TrailSource {
    val attribution: String

    // Every trail passing through these squares of the map grid, whole (also the parts outside them).
    suspend fun ways(squares: List<TileId>): List<OsmWay>
}

enum class TrailUse {
    ALL,

    // Rideable: an MTB grade, bikes allowed, or a forest road.
    BIKE,
}

data class TrailFilter(
    val use: TrailUse = TrailUse.ALL,
    // Forest and farm roads (OSM highway=track).
    val includeForestRoads: Boolean = true,
    // For bikes: leave out trails graded harder than this (mtb:scale 0–6). Ungraded trails stay.
    val maxMtbScale: Int? = null,
) {
    fun accepts(way: TrailWay): Boolean {
        if (!includeForestRoads && way.kind == TrailKind.TRACK) return false
        if (use == TrailUse.BIKE) {
            if (!way.isRideable) return false
            val grade = way.mtbGrade
            if (maxMtbScale != null && grade != null && grade > maxMtbScale) return false
        }
        return true
    }
}

// A stored trail with how much of it has been covered.
data class TrailWay(
    val osmId: Long,
    val kind: TrailKind,
    val name: String?,
    val sacScale: String?,
    val mtbScale: String?,
    val surface: String?,
    val bicycle: String?,
    val lengthMeters: Double,
    val bounds: BoundingBox,
    val points: List<GeoPoint>,
    val nodes: List<Long>,
    val covered: PieceSet,
) {
    // The grade's digit: "2+" → 2.
    val mtbGrade: Int? get() = mtbScale?.firstOrNull()?.digitToIntOrNull()

    val isRideable: Boolean
        get() = bicycle != "no" && (mtbScale != null || bicycle in setOf("yes", "designated", "permissive") || kind == TrailKind.TRACK)

    val coveredShare: Double get() = covered.share

    val coveredMeters: Double get() = lengthMeters * coveredShare
}

// One bit per piece of a way.
class PieceSet(val count: Int, val bytes: ByteArray = ByteArray((count + 7) / 8)) {
    operator fun get(index: Int): Boolean = bytes[index / 8].toInt() and (1 shl (index % 8)) != 0

    fun set(index: Int) {
        bytes[index / 8] = (bytes[index / 8].toInt() or (1 shl (index % 8))).toByte()
    }

    val coveredCount: Int get() = (0 until count).count(::get)

    val share: Double get() = if (count == 0) 0.0 else coveredCount.toDouble() / count

    fun copy(): PieceSet = PieceSet(count, bytes.copyOf())
}

// Always the same trails, wherever asked: for demo mode and tests.
class FixedTrailSource(private val ways: List<OsmWay>) : TrailSource {
    override val attribution = "© OpenStreetMap contributors"

    override suspend fun ways(squares: List<TileId>): List<OsmWay> = ways
}

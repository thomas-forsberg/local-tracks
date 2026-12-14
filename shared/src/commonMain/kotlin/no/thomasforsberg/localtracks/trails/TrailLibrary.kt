package no.thomasforsberg.localtracks.trails

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import no.thomasforsberg.localtracks.auto.AutoRecordStore
import no.thomasforsberg.localtracks.db.LocalTracksDatabase
import no.thomasforsberg.localtracks.db.Trail_way
import no.thomasforsberg.localtracks.geo.distanceMeters
import no.thomasforsberg.localtracks.maps.BoundingBox
import no.thomasforsberg.localtracks.maps.MapRegion
import no.thomasforsberg.localtracks.maps.MapRegionKind
import no.thomasforsberg.localtracks.maps.REGION_GRID_ZOOM
import no.thomasforsberg.localtracks.maps.TileArea
import no.thomasforsberg.localtracks.maps.TileId
import no.thomasforsberg.localtracks.maps.WebMercator
import no.thomasforsberg.localtracks.routes.GeoPoint
import no.thomasforsberg.localtracks.routes.lengthMeters
import no.thomasforsberg.localtracks.storage.ActivityRepository
import kotlin.coroutines.CoroutineContext
import kotlin.math.floor
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

// A line to draw: part of a trail that's all covered or all not.
data class TrailLine(val osmId: Long, val kind: TrailKind, val covered: Boolean, val points: List<GeoPoint>)

// Trails that connect into one network, like the paths through a patch of forest. OSM stores trails as
// pieces between junctions, rarely more than a few hundred metres long; a network is what's worth a trip.
data class TrailNetwork(
    // The smallest OSM way id in it, stable between downloads as long as OSM doesn't change.
    val id: Long,
    // Its named trails, longest first.
    val names: List<String>,
    // The kind most of it is.
    val kind: TrailKind,
    val lengthMeters: Double,
    val coveredMeters: Double,
    val sacScale: String?,
    val mtbScale: String?,
    // The surface most of it has, where tagged.
    val surface: String?,
    val wayIds: List<Long>,
    val bounds: BoundingBox,
    // From the position asked about; null when none was given.
    val distanceMeters: Double?,
) {
    val coveredShare: Double get() = if (lengthMeters == 0.0) 0.0 else coveredMeters / lengthMeters

    val isExplored: Boolean get() = coveredShare >= TrailCoverage.EXPLORED_SHARE

    val name: String? get() = names.firstOrNull()
}

data class TrailScore(val totalMeters: Double, val exploredMeters: Double) {
    val share: Double get() = if (totalMeters == 0.0) 0.0 else exploredMeters / totalMeters
}

// Trails from OpenStreetMap for the downloaded map areas, and how much of them the user's activities
// have covered. Trails are downloaded per map area (the same grid squares Kartverket already sees);
// comparing them with activities happens on the phone, and nothing about the activities leaves it.
class TrailLibrary(
    private val database: LocalTracksDatabase,
    private val activities: ActivityRepository,
    private val source: TrailSource,
    private val clock: Clock = Clock.System,
    private val workContext: CoroutineContext = Dispatchers.Default,
    // Smaller networks are left out: short bits that lead nowhere.
    private val minNetworkMeters: Double = MIN_NETWORK_METERS,
) {
    // For Swift, where Kotlin default arguments aren't available.
    constructor(database: LocalTracksDatabase, activities: ActivityRepository, source: TrailSource) :
        this(database, activities, source, Clock.System)

    private val queries get() = database.trailQueries

    // Saving downloaded trails and matching take turns, so no new way is marked matched unseen.
    private val lock = Mutex()

    val attribution: String get() = source.attribution

    // Auto-record's home. Trails are downloaded and shown only within RADIUS_METERS of it; without a
    // home, everywhere in the map areas.
    val home: GeoPoint?
        get() = AutoRecordStore(database).settings().home?.let { GeoPoint(it.latitude, it.longitude) }

    // Whether any of the area's squares (near home) has no trails yet, or trails older than a month.
    fun needsDownload(region: MapRegion): Boolean = staleSquares(listOf(region), REFRESH_AFTER).isNotEmpty()

    // Whether every square of the area (near home) has trails, however old.
    fun hasTrails(region: MapRegion): Boolean = region.kind == MapRegionKind.AREA && staleSquares(listOf(region), Duration.INFINITE).isEmpty()

    // How many requests are still to make for these map areas.
    fun pendingRequests(regions: List<MapRegion>): Int = pendingBlocks(regions).size

    // Fetches the trails of the block of squares nearest home that needs it. Returns false when none
    // does. Throws when the request fails; @Throws makes that a Swift error.
    @Throws(Exception::class)
    suspend fun downloadNext(regions: List<MapRegion>): Boolean {
        val block = pendingBlocks(regions).firstOrNull() ?: return false
        val bounds = TileArea(REGION_GRID_ZOOM, block.minOf { it.x }, block.minOf { it.y }, block.maxOf { it.x }, block.maxOf { it.y }).bounds
        val ways = source.ways(bounds)
        lock.withLock { withContext(workContext) { save(block, ways) } }
        return true
    }

    // Every request one after the other.
    @Throws(Exception::class)
    suspend fun download(region: MapRegion) {
        while (downloadNext(listOf(region))) Unit
    }

    // Forgets trails in squares no downloaded map area covers any more (or that are too far from home).
    fun removeSquaresOutside(regions: List<MapRegion>) {
        val kept = wantedSquares(regions).toSet()
        database.transaction {
            queries.squares().executeAsList().filter { TileId(REGION_GRID_ZOOM, it.x.toInt(), it.y.toInt()) !in kept }.forEach {
                queries.forgetSquareWays(it.x, it.y)
                queries.deleteSquare(it.x, it.y)
            }
            queries.deleteWaysInNoSquare()
        }
    }

    // Compares new activities with all trails, and new trails with all activities. Returns how many
    // activities were checked for the first time.
    suspend fun matchNewActivities(): Int = lock.withLock {
        withContext(workContext) {
            if (queries.anyCheckedActivityDeleted().executeAsOne()) {
                database.transaction {
                    queries.forgetAllCoverage()
                    queries.forgetCheckedActivities()
                }
            }
            val counted = queries.countedActivityBounds().executeAsList()
            val checked = queries.checkedActivities().executeAsList().toSet()
            val pending = queries.waysNeedingMatch().executeAsList().map { it.toTrailWay() }
            val unchecked = counted.filter { it.activity_id !in checked }
            if (unchecked.isEmpty() && pending.isEmpty()) return@withContext 0
            val coverage = HashMap<Long, PieceSet>()
            for (activity in counted) {
                val box = BoundingBox(
                    west = activity.west!! - MARGIN_DEGREES,
                    south = activity.south!! - MARGIN_DEGREES,
                    east = activity.east!! + MARGIN_DEGREES,
                    north = activity.north!! + MARGIN_DEGREES,
                )
                val candidates = if (activity.activity_id in checked) pending.filter { it.bounds.overlaps(box) } else waysIn(box)
                if (candidates.isEmpty()) continue
                val index = TrackIndex(segments(activity.activity_id))
                if (index.isEmpty) continue
                for (way in candidates) {
                    val covered = coverage[way.osmId] ?: way.covered.copy()
                    if (index.cover(way, covered)) coverage[way.osmId] = covered
                }
            }
            database.transaction {
                coverage.forEach { (osmId, covered) -> queries.saveCoverage(covered.bytes, osmId) }
                unchecked.forEach { queries.markChecked(it.activity_id) }
                queries.markAllMatched()
            }
            unchecked.size
        }
    }

    fun hasAnyTrails(): Boolean = queries.wayCount().executeAsOne() > 0

    // Every trail in the networks shown, split into covered and uncovered lines.
    suspend fun lines(filter: TrailFilter): List<TrailLine> = withContext(workContext) {
        networkWays(filter).flatten().flatMap { it.lines() }
    }

    suspend fun lines(network: TrailNetwork): List<TrailLine> = withContext(workContext) {
        val ids = network.wayIds.toSet()
        waysIn(network.bounds).filter { it.osmId in ids }.flatMap { it.lines() }
    }

    // Networks of at least minNetworkMeters, nearest first: to the position given, otherwise to home.
    // Without either, longest first.
    suspend fun networks(filter: TrailFilter, near: GeoPoint?): List<TrailNetwork> = withContext(workContext) {
        val from = near ?: home
        val networks = networkWays(filter).map { it.toNetwork(from) }
        if (from == null) networks.sortedByDescending { it.lengthMeters } else networks.sortedBy { it.distanceMeters }
    }

    // How much of the trails shown (near home) the activities have covered.
    suspend fun score(filter: TrailFilter): TrailScore = withContext(workContext) {
        val ways = networkWays(filter).flatten()
        TrailScore(ways.sumOf { it.lengthMeters }, ways.sumOf { it.coveredMeters })
    }

    private fun save(block: List<TileId>, ways: List<OsmWay>) {
        val squares = block.toSet()
        val now = clock.now()
        database.transaction {
            block.forEach {
                queries.forgetSquareWays(it.x.toLong(), it.y.toLong())
                queries.saveSquare(it.x.toLong(), it.y.toLong(), now)
            }
            for (way in ways) {
                // Ways reaching into the block from outside it without a point inside are left to their own square.
                val inside = way.points.map(::squareOf).filter { it in squares }.toSet()
                if (inside.isEmpty()) continue
                store(way)
                inside.forEach { queries.addWayToSquare(way.id, it.x.toLong(), it.y.toLong()) }
            }
            queries.deleteWaysInNoSquare()
        }
    }

    private fun store(way: OsmWay) {
        val geometry = TrailCodec.encodePoints(way.points)
        val nodes = TrailCodec.encodeNodes(way.nodes)
        val stored = queries.wayGeometry(way.id).executeAsOneOrNull()
        if (stored != null && stored.contentEquals(geometry)) {
            queries.updateWayTags(way.kind, way.name, way.sacScale, way.mtbScale, way.surface, way.bicycle, nodes, way.id)
            return
        }
        // New, or redrawn in OSM: what was covered no longer lines up, so it's worked out again.
        if (stored != null) queries.deleteWay(way.id)
        val length = way.points.lengthMeters()
        queries.insertWay(
            way.id, way.kind, way.name, way.sacScale, way.mtbScale, way.surface, way.bicycle, length,
            way.points.minOf { it.latitude }, way.points.minOf { it.longitude },
            way.points.maxOf { it.latitude }, way.points.maxOf { it.longitude },
            geometry, nodes, PieceSet(TrailCoverage.pieceCount(length)).bytes,
        )
    }

    private fun staleSquares(regions: List<MapRegion>, maxAge: Duration): List<TileId> {
        val fetched = queries.squares().executeAsList().associate { TileId(REGION_GRID_ZOOM, it.x.toInt(), it.y.toInt()) to it.fetched_at }
        val now = clock.now()
        return wantedSquares(regions).filter { square -> fetched[square]?.let { now - it > maxAge } ?: true }
    }

    // The areas' squares within RADIUS_METERS of home (all of them without a home).
    private fun wantedSquares(regions: List<MapRegion>): List<TileId> {
        val home = home
        return regions.flatMap { it.squares() }.distinct().filter { home == null || it.distanceFrom(home) <= RADIUS_METERS }
    }

    // Requests by block, nearest home first.
    private fun pendingBlocks(regions: List<MapRegion>): List<List<TileId>> {
        val home = home
        val blocks = blocks(staleSquares(regions, REFRESH_AFTER))
        return if (home == null) blocks else blocks.sortedBy { block -> block.minOf { it.distanceFrom(home) } }
    }

    private fun MapRegion.squares(): List<TileId> =
        if (kind == MapRegionKind.AREA) spec.area.at(REGION_GRID_ZOOM).tiles().toList() else emptyList()

    private fun segments(activityId: Long): List<List<GeoPoint>> =
        activities.trackPoints(activityId).groupBy { it.segmentIndex }.values.map { points ->
            points.map { GeoPoint(it.point.latitude, it.point.longitude) }
        }

    private fun waysIn(box: BoundingBox): List<TrailWay> =
        queries.waysIn(south = box.south, north = box.north, west = box.west, east = box.east).executeAsList().map { it.toTrailWay() }

    private fun allWays(filter: TrailFilter): List<TrailWay> {
        val home = home
        return queries.allWays().executeAsList().map { it.toTrailWay() }
            .filter { filter.accepts(it) && (home == null || it.bounds.distanceFrom(home) <= RADIUS_METERS) }
    }

    private fun networkWays(filter: TrailFilter): List<List<TrailWay>> =
        group(allWays(filter)).filter { network -> network.sumOf { it.lengthMeters } >= minNetworkMeters }

    private fun TrailWay.lines(): List<TrailLine> =
        TrailCoverage.runs(points, covered).map { (isCovered, line) -> TrailLine(osmId, kind, isCovered, line) }

    private fun List<TrailWay>.toNetwork(near: GeoPoint?): TrailNetwork {
        fun <T> mostOf(value: (TrailWay) -> T?): T? =
            mapNotNull { way -> value(way)?.let { it to way.lengthMeters } }
                .groupBy({ it.first }, { it.second }).maxByOrNull { it.value.sum() }?.key
        return TrailNetwork(
            id = minOf { it.osmId },
            names = mapNotNull { way -> way.name?.let { it to way.lengthMeters } }
                .groupBy({ it.first }, { it.second }).entries.sortedByDescending { it.value.sum() }.map { it.key },
            kind = mostOf { it.kind } ?: TrailKind.PATH,
            lengthMeters = sumOf { it.lengthMeters },
            coveredMeters = sumOf { it.coveredMeters },
            sacScale = mapNotNull { it.sacScale }.maxOrNull(),
            mtbScale = mapNotNull { it.mtbScale }.maxOrNull(),
            surface = mostOf { it.surface },
            wayIds = map { it.osmId }.sorted(),
            bounds = BoundingBox(
                west = minOf { it.bounds.west },
                south = minOf { it.bounds.south },
                east = maxOf { it.bounds.east },
                north = maxOf { it.bounds.north },
            ),
            distanceMeters = near?.let { here ->
                minOf { way -> way.points.minOf { distanceMeters(here.latitude, here.longitude, it.latitude, it.longitude) } }
            },
        )
    }

    companion object {
        val REFRESH_AFTER = 30.days

        // How far from home trails are downloaded and shown.
        const val RADIUS_METERS = 25_000.0

        // Squares per side of one request: 3 × 3 squares is about 30 × 30 km in southern Norway.
        const val BLOCK_SQUARES = 3

        const val MIN_NETWORK_METERS = 3_000.0

        // Around an activity's box, so trails just outside it still count: more than the corridor.
        private const val MARGIN_DEGREES = 0.0005

        internal fun squareOf(point: GeoPoint) = TileId(
            REGION_GRID_ZOOM,
            floor(WebMercator.tileX(point.longitude, REGION_GRID_ZOOM)).toInt(),
            floor(WebMercator.tileY(point.latitude, REGION_GRID_ZOOM)).toInt(),
        )

        private fun TileId.distanceFrom(point: GeoPoint): Double =
            TileArea(zoom, x, y, x, y).bounds.distanceFrom(point)

        internal fun blocks(squares: List<TileId>): List<List<TileId>> =
            squares.groupBy { (it.x / BLOCK_SQUARES) to (it.y / BLOCK_SQUARES) }.values.toList()

        // Joins the ways into networks: ways sharing any node (meeting or crossing) belong together.
        internal fun group(ways: List<TrailWay>): List<List<TrailWay>> {
            val parent = IntArray(ways.size) { it }
            fun root(i: Int): Int {
                var r = i
                while (parent[r] != r) r = parent[r]
                var j = i
                while (parent[j] != r) j = parent[j].also { parent[j] = r }
                return r
            }
            val owner = HashMap<Long, Int>()
            ways.forEachIndexed { i, way ->
                way.nodes.forEach { node -> owner[node]?.let { parent[root(i)] = root(it) } ?: owner.put(node, i) }
            }
            return ways.indices.groupBy(::root).values.map { group -> group.map { ways[it] } }
        }
    }
}

// From the point to the nearest part of the box; 0 inside it.
internal fun BoundingBox.distanceFrom(point: GeoPoint): Double =
    distanceMeters(point.latitude, point.longitude, point.latitude.coerceIn(south, north), point.longitude.coerceIn(west, east))

internal fun BoundingBox.overlaps(other: BoundingBox) =
    east >= other.west && west <= other.east && north >= other.south && south <= other.north

private fun Trail_way.toTrailWay() = TrailWay(
    osmId = osm_id,
    kind = kind,
    name = name,
    sacScale = sac_scale,
    mtbScale = mtb_scale,
    surface = surface,
    bicycle = bicycle,
    lengthMeters = length_meters,
    bounds = BoundingBox(west = min_longitude, south = min_latitude, east = max_longitude, north = max_latitude),
    points = TrailCodec.decodePoints(geometry),
    nodes = TrailCodec.decodeNodes(nodes),
    covered = PieceSet(TrailCoverage.pieceCount(length_meters), covered),
)

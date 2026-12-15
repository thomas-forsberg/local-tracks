package no.thomasforsberg.localtracks.trails

import no.thomasforsberg.localtracks.maps.REGION_GRID_ZOOM
import no.thomasforsberg.localtracks.maps.TileId
import no.thomasforsberg.localtracks.maps.WebMercator
import no.thomasforsberg.localtracks.routes.GeoPoint
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

// Trails cut into the map grid's squares, one file per square, built from an OpenStreetMap extract.
// A trail is in every square it passes through, whole. Ids, node ids and coordinates are stored as the
// difference from the one before, in variable-length integers: about 4 bytes a point.
object TrailPack {
    const val VERSION = 1
    private val MAGIC = "SPT".encodeToByteArray()
    private const val SCALE = 1e7

    // Relative to where the files are published.
    fun path(square: TileId): String = "v$VERSION/${square.zoom}/${square.x}/${square.y}.bin"

    const val INDEX_PATH = "v$VERSION/index.json"

    // The squares a trail passes through, also those it only crosses between two points.
    fun squaresOf(points: List<GeoPoint>): Set<TileId> {
        val squares = HashSet<TileId>()
        fun add(x: Double, y: Double) {
            squares += TileId(REGION_GRID_ZOOM, floor(x).toInt(), floor(y).toInt())
        }
        var previous: Pair<Double, Double>? = null
        for (point in points) {
            val x = WebMercator.tileX(point.longitude, REGION_GRID_ZOOM)
            val y = WebMercator.tileY(point.latitude, REGION_GRID_ZOOM)
            previous?.let { (px, py) ->
                if (floor(px) != floor(x) || floor(py) != floor(y)) {
                    // Small enough steps not to skip the corner of a square.
                    val steps = ceil(max(abs(x - px), abs(y - py)) * 20).toInt()
                    for (i in 1 until steps) add(px + (x - px) * i / steps, py + (y - py) * i / steps)
                }
            }
            add(x, y)
            previous = x to y
        }
        return squares
    }

    fun encode(ways: List<OsmWay>): ByteArray = Writer().apply { ways.sortedBy { it.id }.forEach(::add) }.toByteArray()

    // Throws TrailDownloadException for a file it can't read.
    fun decode(bytes: ByteArray): List<OsmWay> {
        val reader = Reader(bytes)
        if (bytes.size < 4 || bytes.copyOfRange(0, 3).contentEquals(MAGIC).not()) throw TrailDownloadException("Not a trail file")
        reader.position = 3
        val version = reader.byte()
        if (version != VERSION) throw TrailDownloadException("Trail file version $version")
        var id = 0L
        return List(reader.varint().toInt()) {
            id += reader.signed()
            val kind = TrailKind.entries[reader.byte()]
            val name = reader.text()
            val sacScale = reader.text()
            val mtbScale = reader.text()
            val surface = reader.text()
            val bicycle = reader.text()
            val count = reader.varint().toInt()
            var node = 0L
            val nodes = List(count) { node += reader.signed(); node }
            var latitude = 0L
            var longitude = 0L
            val points = List(count) {
                latitude += reader.signed()
                longitude += reader.signed()
                GeoPoint(latitude / SCALE, longitude / SCALE)
            }
            OsmWay(id, kind, name, sacScale, mtbScale, surface, bicycle, nodes, points)
        }
    }

    // Collects one square's trails, in order of id.
    class Writer {
        private val body = Buffer()
        private var count = 0L
        private var lastId = 0L

        val isEmpty: Boolean get() = count == 0L

        fun add(way: OsmWay) {
            body.signed(way.id - lastId)
            lastId = way.id
            body.byte(way.kind.ordinal)
            listOf(way.name, way.sacScale, way.mtbScale, way.surface, way.bicycle).forEach(body::text)
            body.varint(way.points.size.toLong())
            way.nodes.fold(0L) { previous, node -> body.signed(node - previous); node }
            var latitude = 0L
            var longitude = 0L
            way.points.forEach { point ->
                val lat = (point.latitude * SCALE).roundToInt().toLong()
                val lon = (point.longitude * SCALE).roundToInt().toLong()
                body.signed(lat - latitude)
                body.signed(lon - longitude)
                latitude = lat
                longitude = lon
            }
            count++
        }

        fun toByteArray(): ByteArray {
            val header = Buffer()
            MAGIC.forEach { header.byte(it.toInt()) }
            header.byte(VERSION)
            header.varint(count)
            return header.toByteArray() + body.toByteArray()
        }
    }

    private class Buffer {
        private var bytes = ByteArray(1024)
        private var size = 0

        fun byte(value: Int) {
            if (size == bytes.size) bytes = bytes.copyOf(size * 2)
            bytes[size++] = value.toByte()
        }

        fun varint(value: Long) {
            var rest = value
            while (rest and 0x7FL.inv() != 0L) {
                byte(((rest and 0x7F) or 0x80).toInt())
                rest = rest ushr 7
            }
            byte(rest.toInt())
        }

        // Zigzag, so small negative numbers stay small.
        fun signed(value: Long) = varint((value shl 1) xor (value shr 63))

        // Length + 1, so 0 is null.
        fun text(value: String?) {
            if (value == null) return varint(0)
            val utf8 = value.encodeToByteArray()
            varint(utf8.size + 1L)
            utf8.forEach { byte(it.toInt()) }
        }

        fun toByteArray(): ByteArray = bytes.copyOf(size)
    }

    private class Reader(private val bytes: ByteArray) {
        var position = 0

        fun byte(): Int {
            if (position >= bytes.size) throw TrailDownloadException("Trail file ends too early")
            return bytes[position++].toInt() and 0xFF
        }

        fun varint(): Long {
            var value = 0L
            var shift = 0
            while (true) {
                val b = byte()
                value = value or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return value
                shift += 7
            }
        }

        fun signed(): Long = varint().let { (it ushr 1) xor -(it and 1) }

        fun text(): String? {
            val length = varint().toInt()
            if (length == 0) return null
            if (position + length - 1 > bytes.size) throw TrailDownloadException("Trail file ends too early")
            return bytes.decodeToString(position, position + length - 1).also { position += length - 1 }
        }
    }
}

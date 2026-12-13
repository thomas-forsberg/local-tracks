package no.thomasforsberg.localtracks.trails

import no.thomasforsberg.localtracks.routes.GeoPoint
import kotlin.math.roundToInt

// Compact blobs for trail geometry: 8 bytes a point (1e-7 degrees, about 1 cm) and 8 bytes a node id,
// little-endian.
internal object TrailCodec {
    private const val SCALE = 1e7

    fun encodePoints(points: List<GeoPoint>): ByteArray {
        val bytes = ByteArray(points.size * 8)
        points.forEachIndexed { i, p ->
            bytes.putInt(i * 8, (p.latitude * SCALE).roundToInt())
            bytes.putInt(i * 8 + 4, (p.longitude * SCALE).roundToInt())
        }
        return bytes
    }

    fun decodePoints(bytes: ByteArray): List<GeoPoint> =
        List(bytes.size / 8) { i -> GeoPoint(bytes.getInt(i * 8) / SCALE, bytes.getInt(i * 8 + 4) / SCALE) }

    fun encodeNodes(nodes: List<Long>): ByteArray {
        val bytes = ByteArray(nodes.size * 8)
        nodes.forEachIndexed { i, node ->
            bytes.putInt(i * 8, node.toInt())
            bytes.putInt(i * 8 + 4, (node ushr 32).toInt())
        }
        return bytes
    }

    fun decodeNodes(bytes: ByteArray): List<Long> =
        List(bytes.size / 8) { i -> (bytes.getInt(i * 8).toLong() and 0xFFFFFFFFL) or (bytes.getInt(i * 8 + 4).toLong() shl 32) }

    private fun ByteArray.putInt(at: Int, value: Int) {
        for (b in 0 until 4) this[at + b] = (value ushr (8 * b)).toByte()
    }

    private fun ByteArray.getInt(at: Int): Int =
        (0 until 4).fold(0) { acc, b -> acc or ((this[at + b].toInt() and 0xFF) shl (8 * b)) }
}

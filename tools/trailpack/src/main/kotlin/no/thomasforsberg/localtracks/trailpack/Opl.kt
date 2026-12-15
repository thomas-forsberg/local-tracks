package no.thomasforsberg.localtracks.trailpack

import no.thomasforsberg.localtracks.routes.GeoPoint
import no.thomasforsberg.localtracks.trails.OsmTrails
import no.thomasforsberg.localtracks.trails.OsmWay

// Reads ways from osmium's OPL text format, with node locations added (osmium add-locations-to-ways):
// "w12 Thighway=path,name=Gamle%20%sti Nn1x10.5y59.9,n2x10.6y59.91". Other lines are skipped.
object Opl {
    fun trail(line: String): OsmWay? {
        if (!line.startsWith("w")) return null
        val fields = line.split(' ')
        val id = fields[0].drop(1).toLong()
        val tags = fields.field('T')?.takeIf { it.isNotEmpty() }?.split(',')?.associate { tag ->
            val (key, value) = tag.split('=', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            unescape(key) to unescape(value)
        }.orEmpty()
        val refs = fields.field('N')?.takeIf { it.isNotEmpty() }?.split(',').orEmpty()
        val nodes = ArrayList<Long>(refs.size)
        val points = ArrayList<GeoPoint>(refs.size)
        for (ref in refs) {
            val x = ref.indexOf('x')
            val y = ref.indexOf('y')
            // A node outside the extract has no location.
            if (x < 0 || y < 0 || y == x + 1 || y == ref.length - 1) return null
            nodes += ref.substring(1, x).toLong()
            points += GeoPoint(ref.substring(y + 1).toDouble(), ref.substring(x + 1, y).toDouble())
        }
        return OsmTrails.way(id, tags, nodes, points)
    }

    private fun List<String>.field(key: Char): String? = firstOrNull { it.firstOrNull() == key }?.drop(1)

    // Special characters are written as their hex code point between percent signs: "%20%" is a space.
    internal fun unescape(text: String): String {
        if ('%' !in text) return text
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '%') {
                val end = text.indexOf('%', i + 1)
                out.appendCodePoint(text.substring(i + 1, end).toInt(16))
                i = end + 1
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }
}

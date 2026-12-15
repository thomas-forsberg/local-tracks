package no.thomasforsberg.localtracks.trails

import no.thomasforsberg.localtracks.routes.GeoPoint

// Which OpenStreetMap ways count as trails: paths, forest roads, bridleways and footways, but not
// sidewalks, crossings or private ways.
object OsmTrails {
    // The ways worth reading from an OSM extract; the rest of the rules are in way().
    val HIGHWAYS = listOf("path", "track", "bridleway", "footway")

    fun way(id: Long, tags: Map<String, String>, nodes: List<Long>, points: List<GeoPoint>): OsmWay? {
        val kind = when (tags["highway"]) {
            "path" -> TrailKind.PATH
            "track" -> TrailKind.TRACK
            "footway" -> TrailKind.FOOTWAY
            "bridleway" -> TrailKind.BRIDLEWAY
            else -> return null
        }
        if (kind == TrailKind.FOOTWAY && tags["footway"] in setOf("sidewalk", "crossing")) return null
        if (tags["access"] in setOf("private", "no")) return null
        if (points.size < 2 || nodes.size != points.size) return null
        return OsmWay(
            id = id,
            kind = kind,
            name = tags["name"],
            sacScale = tags["sac_scale"],
            mtbScale = tags["mtb:scale"],
            surface = tags["surface"],
            bicycle = tags["bicycle"],
            nodes = nodes,
            points = points,
        )
    }
}

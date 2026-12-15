package no.thomasforsberg.localtracks.trailpack

import no.thomasforsberg.localtracks.maps.TileId
import no.thomasforsberg.localtracks.trails.TrailPack
import java.io.File
import java.time.Instant

// Cuts the trails of an OPL file into one file per square of the map grid, as the app downloads them.
// Usage: trailpack <trails.opl> <output dir> [OSM data timestamp]
fun main(args: Array<String>) {
    require(args.size >= 2) { "Usage: trailpack <trails.opl> <output dir> [OSM data timestamp]" }
    val (input, output) = args.take(2).map(::File)
    val squares = HashMap<TileId, TrailPack.Writer>()
    var trails = 0
    File(input.path).useLines { lines ->
        lines.mapNotNull(Opl::trail).forEach { way ->
            trails++
            TrailPack.squaresOf(way.points).forEach { squares.getOrPut(it) { TrailPack.Writer() }.add(way) }
        }
    }

    var bytes = 0L
    squares.forEach { (square, writer) ->
        val file = File(output, TrailPack.path(square))
        file.parentFile.mkdirs()
        file.writeBytes(writer.toByteArray().also { bytes += it.size })
    }
    File(output, TrailPack.INDEX_PATH).writeText(
        """{"version":${TrailPack.VERSION},"built":"${Instant.now()}","osmData":"${args.getOrElse(2) { "" }}",""" +
            """"squares":${squares.size},"attribution":"© OpenStreetMap contributors","license":"ODbL 1.0"}""" + "\n",
    )
    println("$trails trails in ${squares.size} squares, ${bytes / 1_000_000} MB")
}

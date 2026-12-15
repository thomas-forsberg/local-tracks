package no.thomasforsberg.localtracks.trailpack

import no.thomasforsberg.localtracks.routes.GeoPoint
import no.thomasforsberg.localtracks.trails.TrailKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OplTest {
    @Test
    fun readsATrailWithItsTagsAndNodes() {
        val way = Opl.trail("w42 Thighway=path,name=Gamle%20%sti%2c%%20%Tj%f8%rn,mtb:scale=1 Nn1x10.5y59.9,n2x10.51y59.91")!!

        assertEquals(42, way.id)
        assertEquals(TrailKind.PATH, way.kind)
        assertEquals("Gamle sti, Tjørn", way.name)
        assertEquals("1", way.mtbScale)
        assertEquals(listOf(1L, 2L), way.nodes)
        assertEquals(listOf(GeoPoint(59.9, 10.5), GeoPoint(59.91, 10.51)), way.points)
    }

    @Test
    fun skipsNodesRoadsAndTrailsLeavingTheExtract() {
        assertNull(Opl.trail("n1 T x10.5y59.9"))
        assertNull(Opl.trail("w1 Thighway=residential Nn1x10.5y59.9,n2x10.51y59.91"))
        assertNull(Opl.trail("w1 Thighway=path Nn1x10.5y59.9,n2x y"))
    }
}

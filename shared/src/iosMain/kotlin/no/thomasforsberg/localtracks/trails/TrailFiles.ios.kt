package no.thomasforsberg.localtracks.trails

import io.ktor.client.engine.darwin.Darwin

// Over URLSession.
fun createIosTrailSource(): TrailSource = TrailFiles(trailHttpClient(Darwin.create()))

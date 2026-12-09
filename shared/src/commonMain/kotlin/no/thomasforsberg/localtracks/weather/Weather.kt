package no.thomasforsberg.localtracks.weather

import kotlin.time.Instant

enum class WeatherMoment { START, END }

data class WeatherReading(
    // The forecast hour the values are for.
    val forecastTime: Instant,
    val temperatureCelsius: Double,
    val windSpeedMetersPerSecond: Double,
    // Null where the forecast has no gusts.
    val windGustMetersPerSecond: Double?,
    // Where the wind blows from, clockwise from north.
    val windFromDegrees: Double,
)

data class ActivityWeather(val start: WeatherReading?, val end: WeatherReading?)

// Where weather comes from; replaceable in tests.
interface WeatherSource {
    // The weather at a place around a time, or null when the forecast doesn't cover it.
    suspend fun reading(latitude: Double, longitude: Double, at: Instant): WeatherReading?
}

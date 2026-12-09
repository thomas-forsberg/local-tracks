package no.thomasforsberg.localtracks.weather

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.cache.HttpCache
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class WeatherException(message: String) : Exception(message)

// MET asks for an identifying User-Agent (app and website, nothing about the user) and for clients to
// respect Expires and Last-Modified, which the cache does.
fun weatherHttpClient(engine: HttpClientEngine): HttpClient = HttpClient(engine) {
    expectSuccess = false
    install(HttpTimeout) {
        requestTimeoutMillis = 20_000
    }
    install(HttpCache)
    defaultRequest {
        header(HttpHeaders.UserAgent, "Sporlos/1 github.com/thomas-forsberg/local-tracks")
    }
}

// MET Norway's Locationforecast (the forecast behind Yr), CC BY 4.0. It has no past weather: the first hour
// is the current one, so a reading has to be fetched within about an hour of the moment it's for.
class MetLocationforecast(private val client: HttpClient) : WeatherSource {
    override suspend fun reading(latitude: Double, longitude: Double, at: Instant): WeatherReading? {
        // "complete" rather than "compact": only it has gusts.
        val response = client.get(
            "https://api.met.no/weatherapi/locationforecast/2.0/complete?lat=${rounded(latitude)}&lon=${rounded(longitude)}",
        )
        if (!response.status.isSuccess()) throw WeatherException("Locationforecast: HTTP ${response.status.value}")
        return nearest(parse(response.bodyAsText()), at)
    }

    companion object {
        private val tolerance = 90.minutes

        // Two decimals, about 1 km: close enough for weather, and the exact position never leaves the phone.
        fun rounded(degrees: Double): String {
            val hundredths = (degrees * 100).roundToLong()
            val sign = if (hundredths < 0) "-" else ""
            val whole = abs(hundredths) / 100
            val fraction = (abs(hundredths) % 100).toString().padStart(2, '0')
            return "$sign$whole.$fraction"
        }

        internal fun parse(json: String): List<WeatherReading> =
            Json.parseToJsonElement(json).jsonObject["properties"]?.jsonObject?.get("timeseries")?.jsonArray.orEmpty().mapNotNull { entry ->
                val step = entry.jsonObject
                val details = step["data"]?.jsonObject?.get("instant")?.jsonObject?.get("details")?.jsonObject ?: return@mapNotNull null
                WeatherReading(
                    forecastTime = Instant.parse(step["time"]?.jsonPrimitive?.content ?: return@mapNotNull null),
                    temperatureCelsius = details.number("air_temperature") ?: return@mapNotNull null,
                    windSpeedMetersPerSecond = details.number("wind_speed") ?: return@mapNotNull null,
                    windGustMetersPerSecond = details.number("wind_speed_of_gust"),
                    windFromDegrees = details.number("wind_from_direction") ?: return@mapNotNull null,
                )
            }

        internal fun nearest(readings: List<WeatherReading>, at: Instant): WeatherReading? =
            readings.filter { (it.forecastTime - at).absoluteValue <= tolerance }.minByOrNull { (it.forecastTime - at).absoluteValue }

        private fun JsonObject.number(name: String): Double? = get(name)?.jsonPrimitive?.doubleOrNull
    }
}

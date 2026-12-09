package no.thomasforsberg.localtracks.weather

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Instant

class MetLocationforecastTest {
    // Trimmed from a real "complete" response: the first hour has gusts, the second doesn't.
    private val json = """
        {"type":"Feature","geometry":{"type":"Point","coordinates":[10.75,59.91,12]},
         "properties":{"meta":{"updated_at":"2026-12-09T11:31:42Z"},"timeseries":[
          {"time":"2026-12-09T12:00:00Z","data":{"instant":{"details":{"air_pressure_at_sea_level":1012.3,"air_temperature":-1.4,
            "wind_from_direction":213.5,"wind_speed":3.2,"wind_speed_of_gust":7.9}},"next_1_hours":{"summary":{"symbol_code":"cloudy"}}}},
          {"time":"2026-12-09T13:00:00Z","data":{"instant":{"details":{"air_temperature":-0.8,"wind_from_direction":250.0,"wind_speed":4.1}}}}
         ]}}
    """.trimIndent()

    private val requests = mutableListOf<HttpRequestData>()

    private fun forecast(status: HttpStatusCode = HttpStatusCode.OK) = MetLocationforecast(
        weatherHttpClient(
            MockEngine { request ->
                requests += request
                respond(json, status, headersOf(HttpHeaders.ContentType, "application/json"))
            },
        ),
    )

    @Test
    fun readsTheHourNearestTheMoment() = runTest {
        val reading = forecast().reading(59.9139, 10.7522, Instant.parse("2026-12-09T12:20:00Z"))

        assertEquals(WeatherReading(Instant.parse("2026-12-09T12:00:00Z"), -1.4, 3.2, 7.9, 213.5), reading)
        assertEquals(
            WeatherReading(Instant.parse("2026-12-09T13:00:00Z"), -0.8, 4.1, null, 250.0),
            forecast().reading(59.9139, 10.7522, Instant.parse("2026-12-09T12:40:00Z")),
        )
    }

    @Test
    fun nothingWhenTheForecastDoesNotCoverTheMoment() = runTest {
        assertNull(forecast().reading(59.9139, 10.7522, Instant.parse("2026-12-09T10:00:00Z")))
    }

    @Test
    fun sendsOnlyARoundedPositionAndTheAppsName() = runTest {
        forecast().reading(59.913_9, -10.752_2, Instant.parse("2026-12-09T12:00:00Z"))

        val request = requests.single()
        assertEquals("https://api.met.no/weatherapi/locationforecast/2.0/complete?lat=59.91&lon=-10.75", request.url.toString())
        assertEquals("Sporlos/1 github.com/thomas-forsberg/local-tracks", request.headers[HttpHeaders.UserAgent])
    }

    @Test
    fun roundsToTwoDecimals() {
        assertEquals(listOf("59.90", "-0.05", "0.00", "10.76", "-179.99"), listOf(59.9, -0.049, 0.001, 10.756, -179.9949).map(MetLocationforecast::rounded))
    }

    @Test
    fun failsOnAnErrorResponse() = runTest {
        assertFailsWith<WeatherException> { forecast(HttpStatusCode.Forbidden).reading(59.91, 10.75, Instant.parse("2026-12-09T12:00:00Z")) }
    }
}

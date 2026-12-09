package no.thomasforsberg.localtracks.weather

import io.ktor.client.engine.darwin.Darwin

// Over URLSession.
fun createIosWeatherSource(): WeatherSource = MetLocationforecast(weatherHttpClient(Darwin.create()))

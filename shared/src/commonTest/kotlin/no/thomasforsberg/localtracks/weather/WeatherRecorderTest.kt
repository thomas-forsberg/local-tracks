package no.thomasforsberg.localtracks.weather

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import no.thomasforsberg.localtracks.auto.HomeLocation
import no.thomasforsberg.localtracks.recording.RecordedPoint
import no.thomasforsberg.localtracks.recording.Sport
import no.thomasforsberg.localtracks.recording.TestClock
import no.thomasforsberg.localtracks.storage.ActivityRepository
import no.thomasforsberg.localtracks.storage.ActivityTotals
import no.thomasforsberg.localtracks.storage.createTestDatabase
import no.thomasforsberg.localtracks.track.TrackPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class WeatherRecorderTest {
    private val start = Instant.parse("2026-12-09T12:00:00Z")
    private val clock = TestClock(start)
    private val repository = ActivityRepository(createTestDatabase())
    private val home = HomeLocation(59.9, 10.7)

    // 1 km north of home.
    private val away = 59.9 + 1_000 / 111_195.08

    private class FakeSource : WeatherSource {
        val requests = mutableListOf<Triple<Double, Double, Instant>>()
        var failing = false

        override suspend fun reading(latitude: Double, longitude: Double, at: Instant): WeatherReading {
            requests += Triple(latitude, longitude, at)
            if (failing) throw WeatherException("offline")
            return WeatherReading(at, temperatureCelsius = requests.size.toDouble(), 3.0, 6.0, 200.0)
        }
    }

    private val source = FakeSource()

    private fun TestScope.recorder() = WeatherRecorder(repository, source, clock, this)

    private fun point(latitude: Double, after: Duration) = RecordedPoint(0, TrackPoint(latitude, 10.7, null, start + after))

    // Leaves home, walks 1 km out over 20 minutes and back again.
    private fun savedWalk(): Long {
        val id = repository.startActivity(Sport.HIKING, start)
        val points = listOf(point(59.9, 0.minutes), point(away, 10.minutes), point(away, 11.minutes), point(59.9, 20.minutes))
        repository.appendPoints(id, 0, points, ActivityTotals(20.minutes, 2_000.0, points.size))
        repository.finishActivity(id, start + 20.minutes, ActivityTotals(20.minutes, 2_000.0, points.size))
        return id
    }

    @Test
    fun theStartReadingComesFromTheFirstPointAwayFromHome() = runTest {
        val id = repository.startActivity(Sport.HIKING, start)
        val recorder = recorder()

        recorder.pointRecorded(id, 59.9, 10.7, start, home)
        recorder.pointRecorded(id, away, 10.7, start + 10.minutes, home)
        recorder.pointRecorded(id, away, 10.7, start + 11.minutes, home)
        advanceUntilIdle()

        assertEquals(listOf(Triple(away, 10.7, start + 10.minutes)), source.requests)
        assertEquals(1.0, repository.weather(id).start?.temperatureCelsius)
    }

    @Test
    fun aFailedStartIsTriedAgainAFewMinutesLater() = runTest {
        val id = repository.startActivity(Sport.HIKING, start)
        val recorder = recorder()
        source.failing = true

        recorder.pointRecorded(id, away, 10.7, start, home)
        advanceUntilIdle()
        clock.advanceBy(1.minutes)
        recorder.pointRecorded(id, away, 10.7, start + 1.minutes, home)
        advanceUntilIdle()
        source.failing = false
        clock.advanceBy(5.minutes)
        recorder.pointRecorded(id, away, 10.7, start + 6.minutes, home)
        advanceUntilIdle()

        assertEquals(listOf(start, start + 6.minutes), source.requests.map { it.third })
        assertEquals(start + 6.minutes, repository.weather(id).start?.forecastTime)
    }

    @Test
    fun savingFetchesTheEndFromTheLastPointAwayFromHome() = runTest {
        val id = savedWalk()
        clock.advanceBy(20.minutes)

        recorder().saved(id, home)

        assertEquals(listOf(start + 10.minutes, start + 11.minutes), source.requests.map { it.third })
        assertEquals(start + 11.minutes, repository.weather(id).end?.forecastTime)
        assertEquals(start + 10.minutes, repository.weather(id).start?.forecastTime, "missed while recording")
    }

    @Test
    fun withoutAHomeEveryPointCounts() = runTest {
        val id = savedWalk()

        recorder().saved(id, home = null)

        assertEquals(listOf(start, start + 20.minutes), source.requests.map { it.third })
    }

    @Test
    fun aWalkThatNeverLeftHomeSendsNothing() = runTest {
        val id = repository.startActivity(Sport.HIKING, start)
        repository.appendPoints(id, 0, listOf(point(59.9, 0.minutes), point(59.9005, 5.minutes)), ActivityTotals(5.minutes, 55.0, 2))

        recorder().pointRecorded(id, 59.9005, 10.7, start, home)
        recorder().saved(id, home)
        advanceUntilIdle()

        assertEquals(emptyList(), source.requests)
    }

    @Test
    fun launchingFillsInRecentActivitiesTheForecastStillCovers() = runTest {
        val recent = savedWalk()
        repository.saveWeather(recent, WeatherMoment.START, WeatherReading(start, 1.0, 1.0, null, 0.0))
        clock.advanceBy(40.minutes)

        recorder().fillInRecent(home)

        assertEquals(listOf(start + 11.minutes), source.requests.map { it.third }, "only the missing end")
        clock.advanceBy(3.minutes * 60)
        recorder().fillInRecent(home)
        assertEquals(1, source.requests.size, "too old")
    }

    @Test
    fun weatherForADeletedActivityIsDropped() = runTest {
        val id = savedWalk()
        repository.delete(id)

        recorder().saved(id, home)
        repository.saveWeather(id, WeatherMoment.END, WeatherReading(start, 1.0, 1.0, null, 0.0))

        assertNull(repository.weather(id).end)
    }

    @Test
    fun deletingAnActivityDeletesItsWeather() = runTest {
        val id = savedWalk()
        recorder().saved(id, home)

        repository.delete(id)

        assertEquals(ActivityWeather(null, null), repository.weather(id))
    }
}

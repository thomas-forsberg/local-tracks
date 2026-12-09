package no.thomasforsberg.localtracks.weather

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import no.thomasforsberg.localtracks.auto.HOME_RADIUS_METERS
import no.thomasforsberg.localtracks.auto.HomeLocation
import no.thomasforsberg.localtracks.recording.RecordedPoint
import no.thomasforsberg.localtracks.storage.ActivityRepository
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

// Stores the weather at the start and end of each activity. The start reading is fetched while recording,
// from the first position away from home; the end reading once the activity is saved, from the last one.
// Positions inside the home circle are never sent.
class WeatherRecorder(
    private val activities: ActivityRepository,
    private val source: WeatherSource,
    private val clock: Clock,
    private val scope: CoroutineScope,
) {
    // For Swift, where Kotlin default arguments aren't available.
    constructor(activities: ActivityRepository, source: WeatherSource) :
        this(activities, source, Clock.System, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    private var startAttempt: Pair<Long, Instant>? = null

    // Called for every recorded point; at most one fetch every few minutes, until the start reading is stored.
    fun pointRecorded(activityId: Long, latitude: Double, longitude: Double, at: Instant, home: HomeLocation?) {
        if (home.contains(latitude, longitude)) return
        val now = clock.now()
        startAttempt?.let { (id, attemptedAt) -> if (id == activityId && now - attemptedAt < RETRY_AFTER) return }
        startAttempt = activityId to now
        scope.launch {
            if (activities.weather(activityId).start == null) fetch(activityId, WeatherMoment.START, latitude, longitude, at)
        }
    }

    // After an activity is saved: the end reading, and the start one if it couldn't be fetched while recording.
    suspend fun saved(activityId: Long, home: HomeLocation?) {
        fillIn(activityId, home)
    }

    // On launch: readings missed while offline, for activities recent enough for the forecast to still cover them.
    suspend fun fillInRecent(home: HomeLocation?) {
        activities.finishedActivityIds(since = clock.now() - COVERED).forEach { fillIn(it, home) }
    }

    private suspend fun fillIn(activityId: Long, home: HomeLocation?) {
        val stored = activities.weather(activityId)
        if (stored.start != null && stored.end != null) return
        val away = activities.trackPoints(activityId).filterNot { home.contains(it.point.latitude, it.point.longitude) }
        if (stored.start == null) away.firstOrNull()?.let { fetch(activityId, WeatherMoment.START, it) }
        if (stored.end == null) away.lastOrNull()?.let { fetch(activityId, WeatherMoment.END, it) }
    }

    private suspend fun fetch(activityId: Long, moment: WeatherMoment, recorded: RecordedPoint) {
        val time = recorded.point.time ?: return
        fetch(activityId, moment, recorded.point.latitude, recorded.point.longitude, time)
    }

    private suspend fun fetch(activityId: Long, moment: WeatherMoment, latitude: Double, longitude: Double, at: Instant) {
        if (clock.now() - at > COVERED) return
        val reading = try {
            source.reading(latitude, longitude, at)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Offline or MET is down: tried again later.
            null
        }
        if (reading != null) activities.saveWeather(activityId, moment, reading)
    }

    private fun HomeLocation?.contains(latitude: Double, longitude: Double) =
        this != null && distanceMetersTo(latitude, longitude) <= HOME_RADIUS_METERS

    private companion object {
        val RETRY_AFTER = 5.minutes

        // The forecast starts at the current hour, so older moments are no longer in it.
        val COVERED = 90.minutes
    }
}

package no.thomasforsberg.localtracks.track

import no.thomasforsberg.localtracks.recording.BarometerReading
import no.thomasforsberg.localtracks.recording.LeadIn
import no.thomasforsberg.localtracks.recording.RecordedPoint
import no.thomasforsberg.localtracks.recording.Sport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class EnergyTest {
    private val start = Instant.parse("2026-09-12T07:00:00Z")

    // One point per second, heading north at the given speed, climbing at the given rate.
    private fun track(seconds: Int, speed: Double, climbPerSecond: Double = 0.0) = (0..seconds).map { second ->
        RecordedPoint(
            segmentIndex = 0,
            point = TrackPoint(
                latitude = 59.9 + second * speed / 111_195.08,
                longitude = 10.7,
                elevationMeters = 100.0 + second * climbPerSecond,
                time = start + second.seconds,
                horizontalAccuracyMeters = 5.0,
                speedMetersPerSecond = speed,
                barometer = BarometerReading(start + second.seconds, second * climbPerSecond, 100.0),
            ),
        )
    }

    private fun perKg(sport: Sport, meters: Double, seconds: Double, climbMeters: Double) = pieceEnergy(sport, meters, seconds, climbMeters).kcalPerKg

    @Test
    fun walkingAt5KilometresAnHourOnTheFlat() {
        assertEquals(2.5, perKg(Sport.HIKING, meters = 5000.0, seconds = 3600.0, climbMeters = 0.0), absoluteTolerance = 1e-9)
    }

    @Test
    fun runningCostsAboutOneKilocaloriePerKgPerKilometre() {
        assertEquals(10.0, perKg(Sport.RUNNING, meters = 10_000.0, seconds = 3600.0, climbMeters = 0.0), absoluteTolerance = 1e-9)
    }

    @Test
    fun climbingAddsToTheCostAndDescendingCountsAsFlat() {
        // 1 m/s up a 10 % slope for 100 s: (6 + 1.8 × 60 × 0.1) ml/kg/min.
        assertEquals(0.14, perKg(Sport.HIKING, meters = 100.0, seconds = 100.0, climbMeters = 10.0), absoluteTolerance = 1e-9)
        assertEquals(
            perKg(Sport.HIKING, 100.0, 100.0, climbMeters = 0.0),
            perKg(Sport.HIKING, 100.0, 100.0, climbMeters = -10.0),
        )
    }

    @Test
    fun theSpeedPicksWalkingOrRunningWhereItIsClear() {
        assertEquals(perKg(Sport.HIKING, 150.0, 100.0, 0.0), perKg(Sport.RUNNING, 150.0, 100.0, 0.0), "walking break on a run")
        assertEquals(perKg(Sport.RUNNING, 250.0, 100.0, 0.0), perKg(Sport.HIKING, 250.0, 100.0, 0.0), "jogging on a hike")
        assertEquals(2 * perKg(Sport.HIKING, 190.0, 100.0, 0.0), perKg(Sport.RUNNING, 190.0, 100.0, 0.0), "in between, the sport decides")
    }

    @Test
    fun onFootAllOfItScalesWithWeight() {
        assertEquals(0.0, pieceEnergy(Sport.RUNNING, 10_000.0, 3600.0, 0.0).fixedKcal)
    }

    @Test
    fun cyclingAt25KilometresAnHourOnTheFlat() {
        // 37 W rolling for 80 kg plus a 10 kg bike, 80 W air: 117 W at the wheel, about 430 kcal an hour.
        val hour = pieceEnergy(Sport.CYCLING, meters = 25_000.0, seconds = 3600.0, climbMeters = 0.0)
        assertEquals(433.0, hour.kcal(80.0), absoluteTolerance = 1.0)
        assertEquals(121, averageCyclingWatts(hour, leadIn = null, movingSeconds = 3600.0, weightKilograms = 80.0))
    }

    @Test
    fun aHeavierRiderPaysForRollingAndClimbingButNotForTheAir() {
        val climb = pieceEnergy(Sport.CYCLING, meters = 100.0, seconds = 30.0, climbMeters = 6.0)
        val flat = pieceEnergy(Sport.CYCLING, meters = 100.0, seconds = 30.0, climbMeters = 0.0)

        // 6 m up for 90 kg is 5.3 kJ at the wheel, 5.4 kcal at 24 % efficiency.
        assertEquals(5.4, climb.kcal(80.0) - flat.kcal(80.0), absoluteTolerance = 0.1)
        assertEquals(climb.kcalPerKg * 10, climb.kcal(90.0) - climb.kcal(80.0), absoluteTolerance = 1e-9)
    }

    @Test
    fun coastingDownhillCostsNothing() {
        assertEquals(ActiveEnergy.ZERO, pieceEnergy(Sport.CYCLING, meters = 100.0, seconds = 10.0, climbMeters = -8.0))
    }

    @Test
    fun averagePowerLeavesOutTheWalkBeforeGpsAndNeedsAWeight() {
        val leadIn = LeadIn(2.minutes, distanceMeters = 150.0, steps = null)
        val ride = pieceEnergy(Sport.CYCLING, meters = 25_000.0, seconds = 3600.0, climbMeters = 0.0) +
            ActiveEnergy(pieceEnergy(Sport.HIKING, 150.0, 120.0, 0.0).kcalPerKg, 0.0)

        assertEquals(121, averageCyclingWatts(ride, leadIn, movingSeconds = 3720.0, weightKilograms = 80.0))
        assertEquals(null, averageCyclingWatts(ride, leadIn, movingSeconds = 3720.0, weightKilograms = 0.0))
    }

    @Test
    fun aRecordedWalkPlusTheStretchBeforeGps() {
        val walk = track(seconds = 3600, speed = 5000.0 / 3600)
        val leadIn = LeadIn(5.minutes, distanceMeters = 400.0, steps = null)

        assertEquals(2.5, activeEnergy(walk, Sport.HIKING, leadIn = null).kcalPerKg, absoluteTolerance = 0.05)
        assertEquals(2.7, activeEnergy(walk, Sport.HIKING, leadIn).kcalPerKg, absoluteTolerance = 0.05)
    }

    @Test
    fun aRecordedClimbCostsMore() {
        val flat = activeEnergy(track(seconds = 600, speed = 1.0), Sport.HIKING, leadIn = null).kcalPerKg
        val uphill = activeEnergy(track(seconds = 600, speed = 1.0, climbPerSecond = 0.1), Sport.HIKING, leadIn = null).kcalPerKg

        // 10 % up: 6 + 10.8 ml/kg/min instead of 6.
        assertEquals(16.8 / 6, uphill / flat, absoluteTolerance = 0.05)
    }

    @Test
    fun nothingRecordedCostsNothing() {
        assertEquals(ActiveEnergy.ZERO, activeEnergy(emptyList(), Sport.CYCLING, leadIn = null))
    }

    @Test
    fun shownForTheUsersWeight() {
        assertEquals(215, activeKcal(ActiveEnergy(kcalPerKg = 2.5, fixedKcal = 15.0), weightKilograms = 80.0))
    }
}

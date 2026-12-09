package no.thomasforsberg.localtracks.track

import no.thomasforsberg.localtracks.recording.LeadIn
import no.thomasforsberg.localtracks.recording.RecordedPoint
import no.thomasforsberg.localtracks.recording.Sport
import kotlin.math.roundToInt

// Speed and incline are taken over pieces this long, so barometer noise doesn't read as steep slopes.
const val ENERGY_PIECE_METERS = 100.0

// Above this, the running equation applies on foot; below RUN_MIN when the sport is running too
// (walking breaks). In between, the sport decides.
const val WALK_MAX_METERS_PER_SECOND = 2.2
const val RUN_MIN_METERS_PER_SECOND = 1.67

private const val MAX_GRADE = 0.25
private const val KCAL_PER_LITRE_OXYGEN = 5.0

// Cycling: a mid-weight bike, an upright rider on tarmac.
const val BIKE_KILOGRAMS = 10.0
private const val ROLLING_RESISTANCE = 0.006
private const val DRAG_AREA_SQUARE_METERS = 0.4
private const val AIR_DENSITY = 1.2
private const val GRAVITY = 9.81
private const val DRIVETRAIN_EFFICIENCY = 0.97

// Of the energy muscles spend on top of resting, this much reaches the pedals.
private const val MUSCLE_EFFICIENCY = 0.24
private const val JOULES_PER_KCAL = 4184.0

// Decides whether a stretch was coasting; the weight itself is only known when shown.
private const val REFERENCE_RIDER_KILOGRAMS = 75.0

// Active energy (on top of resting), split so the user's weight applies when shown and changing it
// needs no recount: kcal = kcalPerKg × weight + fixedKcal. On foot, all of it scales with weight.
data class ActiveEnergy(val kcalPerKg: Double, val fixedKcal: Double) {
    fun kcal(weightKilograms: Double): Double = kcalPerKg * weightKilograms + fixedKcal

    operator fun plus(other: ActiveEnergy) = ActiveEnergy(kcalPerKg + other.kcalPerKg, fixedKcal + other.fixedKcal)

    companion object {
        val ZERO = ActiveEnergy(0.0, 0.0)
    }
}

// On foot: the ACSM walking and running equations from speed and incline. Cycling: the power needed
// against rolling resistance, gravity and air, divided by muscle efficiency. Only moving time counts;
// the stretch before GPS started counts as flat walking.
fun activeEnergy(points: List<RecordedPoint>, sport: Sport, leadIn: LeadIn?): ActiveEnergy {
    val samples = samplesAlong(points, sport)
    val recorded = if (samples.size < 2) {
        ActiveEnergy.ZERO
    } else {
        val total = samples.last().distance
        val boundaries = generateSequence(ENERGY_PIECE_METERS) { it + ENERGY_PIECE_METERS }.takeWhile { it < total }.toList() + total
        boundaries.fold(ActiveEnergy.ZERO to samples.first()) { (energy, from), boundary ->
            val to = samples.interpolatedAt(boundary)
            val climb = if (to.elevation != null && from.elevation != null) to.elevation - from.elevation else 0.0
            energy + pieceEnergy(sport, to.distance - from.distance, to.movingSeconds - from.movingSeconds, climb) to to
        }.first
    }
    return recorded + ActiveEnergy(leadInKcalPerKg(leadIn), 0.0)
}

fun pieceEnergy(sport: Sport, meters: Double, seconds: Double, climbMeters: Double): ActiveEnergy {
    if (meters <= 0 || seconds <= 0) return ActiveEnergy.ZERO
    return if (sport == Sport.CYCLING) cyclingEnergy(meters, seconds, climbMeters) else ActiveEnergy(onFootKcalPerKg(sport, meters, seconds, climbMeters), 0.0)
}

private fun onFootKcalPerKg(sport: Sport, meters: Double, seconds: Double, climbMeters: Double): Double {
    val speed = meters / seconds
    val grade = (climbMeters / meters).coerceIn(0.0, MAX_GRADE)
    val metersPerMinute = speed * 60
    val running = speed > WALK_MAX_METERS_PER_SECOND || (sport == Sport.RUNNING && speed >= RUN_MIN_METERS_PER_SECOND)
    // ml oxygen per kg per minute, above the 3.5 used at rest.
    val oxygen = if (running) 0.2 * metersPerMinute + 0.9 * metersPerMinute * grade else 0.1 * metersPerMinute + 1.8 * metersPerMinute * grade
    return oxygen * seconds / 60 / 1000 * KCAL_PER_LITRE_OXYGEN
}

// Rolling and climbing scale with the weight of rider and bike, air resistance doesn't. Downhill,
// gravity pays for some or all of it; a stretch that needs no power at all is coasting and costs nothing.
private fun cyclingEnergy(meters: Double, seconds: Double, climbMeters: Double): ActiveEnergy {
    val speed = meters / seconds
    val grade = (climbMeters / meters).coerceIn(-MAX_GRADE, MAX_GRADE)
    val wattsPerKg = speed * GRAVITY * (ROLLING_RESISTANCE + grade)
    val airWatts = 0.5 * AIR_DENSITY * DRAG_AREA_SQUARE_METERS * speed * speed * speed
    if (wattsPerKg * (REFERENCE_RIDER_KILOGRAMS + BIKE_KILOGRAMS) + airWatts <= 0) return ActiveEnergy.ZERO
    val kcalPerJouleAtTheWheel = 1 / (DRIVETRAIN_EFFICIENCY * MUSCLE_EFFICIENCY * JOULES_PER_KCAL)
    return ActiveEnergy(
        kcalPerKg = wattsPerKg * seconds * kcalPerJouleAtTheWheel,
        fixedKcal = (wattsPerKg * BIKE_KILOGRAMS + airWatts) * seconds * kcalPerJouleAtTheWheel,
    )
}

private fun leadInKcalPerKg(leadIn: LeadIn?): Double =
    leadIn?.let { pieceEnergy(Sport.HIKING, it.distanceMeters, it.durationSeconds, climbMeters = 0.0).kcalPerKg } ?: 0.0

// For display: rounded to whole kilocalories.
fun activeKcal(energy: ActiveEnergy, weightKilograms: Double): Int = energy.kcal(weightKilograms).roundToInt()

// A ride's estimated average power at the pedals over its moving time, coasting included as 0 W.
// The walk before GPS started isn't part of the ride. Null without a weight or any riding.
fun averageCyclingWatts(energy: ActiveEnergy, leadIn: LeadIn?, movingSeconds: Double, weightKilograms: Double): Int? {
    val ridingSeconds = movingSeconds - (leadIn?.durationSeconds ?: 0.0)
    if (weightKilograms <= 0 || ridingSeconds <= 0) return null
    val ridingKcal = energy.kcal(weightKilograms) - leadInKcalPerKg(leadIn) * weightKilograms
    return (ridingKcal * JOULES_PER_KCAL * MUSCLE_EFFICIENCY / ridingSeconds).roundToInt()
}

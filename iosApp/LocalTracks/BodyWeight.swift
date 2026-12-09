import Foundation
import Shared

// The user's weight, for calories; kept only on this phone. 0 means not set.
enum BodyWeight {
    static let key = "bodyWeightKilograms"

    // Nil when the weight isn't set or the activity has no energy yet.
    static func kcal(_ energy: ActiveEnergy?, weightKilograms: Double) -> Int? {
        guard let energy, weightKilograms > 0 else { return nil }
        return Int(EnergyKt.activeKcal(energy: energy, weightKilograms: weightKilograms))
    }

    // A ride's estimated average power; nil for other sports, without a weight, or before it's finished.
    static func averageWatts(_ activity: ActivitySummary, weightKilograms: Double) -> Int? {
        guard activity.sport == .cycling, let energy = activity.activeEnergy else { return nil }
        return EnergyKt.averageCyclingWatts(
            energy: energy,
            leadIn: activity.leadIn,
            movingSeconds: activity.totals.movingTimeSeconds,
            weightKilograms: weightKilograms
        )?.intValue
    }
}

import Shared
import UIKit

// Fetches weather for activities when the user has turned it on in Settings.
@MainActor
final class WeatherController {
    static let enabledKey = "weatherEnabled"

    private let recorder: WeatherRecorder
    private let home: () -> HomeLocation?
    private let defaults: UserDefaults

    init(recorder: WeatherRecorder, home: @escaping () -> HomeLocation?, defaults: UserDefaults = .standard) {
        self.recorder = recorder
        self.home = home
        self.defaults = defaults
    }

    var isEnabled: Bool { defaults.bool(forKey: Self.enabledKey) }

    func pointRecorded(activityId: Int64, fix: LocationFix) {
        guard isEnabled else { return }
        recorder.pointRecorded(activityId: activityId, latitude: fix.latitude, longitude: fix.longitude, at: fix.time, home: home())
    }

    // Asks iOS for time to finish, as the app may be in the background when a recording stops.
    func saved(activityId: Int64) {
        guard isEnabled else { return }
        let call = Call(recorder: recorder, home: home())
        let task = UIApplication.shared.beginBackgroundTask(withName: "Weather")
        Task.detached {
            try? await call.recorder.saved(activityId: activityId, home: call.home)
            await UIApplication.shared.endBackgroundTask(task)
        }
    }

    func appBecameActive() {
        guard isEnabled else { return }
        let call = Call(recorder: recorder, home: home())
        Task.detached { try? await call.recorder.fillInRecent(home: call.home) }
    }

    // saved and fillInRecent share no state with the main thread, and a home location never changes.
    private struct Call: @unchecked Sendable {
        let recorder: WeatherRecorder
        let home: HomeLocation?
    }
}

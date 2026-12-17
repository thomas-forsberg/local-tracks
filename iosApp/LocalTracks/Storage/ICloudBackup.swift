import Foundation

// Whether the database folder (activities, home, trails, the auto-record log) is in the phone's iCloud
// backup. Off unless turned on in Settings. Downloaded maps are never included; they can be downloaded again.
@MainActor
@Observable
final class ICloudBackup {
    nonisolated static let key = "backup.iCloud"

    private(set) var isIncluded: Bool
    private(set) var failure: String?
    @ObservationIgnored private let directory: URL
    @ObservationIgnored private let defaults: UserDefaults

    init(directory: URL, defaults: UserDefaults = .standard) {
        self.directory = directory
        self.defaults = defaults
        isIncluded = Self.isIncluded(defaults: defaults)
    }

    nonisolated static func isIncluded(defaults: UserDefaults = .standard) -> Bool {
        defaults.bool(forKey: key)
    }

    func set(_ included: Bool) {
        var directory = directory
        var values = URLResourceValues()
        values.isExcludedFromBackup = !included
        do {
            try directory.setResourceValues(values)
            defaults.set(included, forKey: Self.key)
            isIncluded = included
            failure = nil
        } catch {
            failure = error.localizedDescription
        }
    }
}

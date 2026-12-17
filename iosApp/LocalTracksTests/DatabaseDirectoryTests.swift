import Foundation
import Testing
@testable import LocalTracks

struct DatabaseDirectoryTests {
    private let base = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString, directoryHint: .isDirectory)

    @Test func createsTheFolderExcludedFromBackupByDefault() throws {
        let directory = try DatabaseDirectory.prepare(in: base)

        #expect(FileManager.default.fileExists(atPath: directory.path(percentEncoded: false)))
        #expect(try directory.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup == true)
    }

    @Test func canBeIncludedInBackupAndIsSafeToPrepareAgain() throws {
        _ = try DatabaseDirectory.prepare(in: base)

        let directory = try DatabaseDirectory.prepare(in: base, excludedFromBackup: false)

        #expect(try directory.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup == false)
    }
}

@MainActor
struct ICloudBackupTests {
    private let base = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString, directoryHint: .isDirectory)
    private let defaults = UserDefaults(suiteName: UUID().uuidString)!

    @Test func offUntilTurnedOnAndRememberedAfterThat() throws {
        let directory = try DatabaseDirectory.prepare(in: base, excludedFromBackup: !ICloudBackup.isIncluded(defaults: defaults))
        let backup = ICloudBackup(directory: directory, defaults: defaults)
        #expect(!backup.isIncluded)

        backup.set(true)
        #expect(try directory.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup == false)
        #expect(ICloudBackup.isIncluded(defaults: defaults))
        #expect(ICloudBackup(directory: directory, defaults: defaults).isIncluded)

        backup.set(false)
        #expect(try directory.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup == true)
        #expect(!ICloudBackup.isIncluded(defaults: defaults))
    }
}

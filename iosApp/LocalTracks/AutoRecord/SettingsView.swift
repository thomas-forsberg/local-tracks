import Shared
import SwiftUI

struct SettingsView: View {
    let autoRecord: AutoRecordController
    let backup: ICloudBackup
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var isEnabling = false
    @AppStorage(BodyWeight.key) private var weightKilograms = 0.0
    @AppStorage(WeatherController.enabledKey) private var weatherEnabled = false
    @AppStorage(LocalNotifier.startKey) private var notifyOnStart = true

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Toggle("Record when I leave home", isOn: Binding(
                        get: { autoRecord.isEnabled },
                        set: { on in
                            if on {
                                Task {
                                    isEnabling = true
                                    await autoRecord.enable()
                                    isEnabling = false
                                }
                            } else {
                                autoRecord.disable()
                            }
                        }
                    ))
                    .disabled(autoRecord.settings.home == nil || isEnabling)

                    Toggle("Notify when recording starts", isOn: $notifyOnStart)

                    NavigationLink {
                        HomePickerView(autoRecord: autoRecord)
                    } label: {
                        LabeledContent("Home", value: autoRecord.settings.home == nil ? String(localized: "Not set") : String(localized: "Set"))
                    }

                    if autoRecord.isEnabled {
                        LabeledContent("Now", value: autoRecord.phase.description)
                    }
                    if let log = autoRecord.log {
                        NavigationLink("Auto-record log") { AutoRecordLogView(log: log) }
                    }
                    if autoRecord.needsAlwaysLocation {
                        VStack(alignment: .leading, spacing: 8) {
                            Label("Location access must be set to Always for this to work.", systemImage: "location.slash")
                                .foregroundStyle(.orange)
                            Button("Open Settings") {
                                if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                            }
                        }
                    }
                } header: {
                    Text("Auto-record")
                } footer: {
                    Text("When you leave home on foot or by bike, recording starts by itself and stops when you're back. Leaving by car doesn't start anything until you're home again. Short trips are deleted. Your home is stored only on this phone.")
                }
                Section {
                    LabeledContent("Weight") {
                        HStack(spacing: 4) {
                            TextField("Not set", value: Binding(
                                get: { weightKilograms > 0 ? weightKilograms : nil },
                                set: { weightKilograms = max(0, $0 ?? 0) }
                            ), format: .number.precision(.fractionLength(0...1)))
                            .keyboardType(.decimalPad)
                            .multilineTextAlignment(.trailing)
                            Text("kg").foregroundStyle(Theme.inkSecondary)
                        }
                    }
                } header: {
                    Text("You")
                } footer: {
                    Text("Used to estimate the calories you burn. Stored only on this phone.")
                }
                Section {
                    Toggle("Add weather to activities", isOn: $weatherEnabled)
                } header: {
                    Text("Weather")
                } footer: {
                    Text("Temperature and wind at the start and end of each activity, from MET Norway. They see your position rounded to about 1 km, never from inside your home circle, and your internet address. Weather data: MET Norway, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).")
                }
                Section {
                    Toggle("Include in iCloud backup", isOn: Binding(get: { backup.isIncluded }, set: { backup.set($0) }))
                    if let failure = backup.failure {
                        Text(failure).font(.footnote).foregroundStyle(.orange)
                    }
                } header: {
                    Text("Backup")
                } footer: {
                    Text("Your activities, home and settings go into this iPhone's iCloud backup, so they come back when you restore it or move to a new phone. Downloaded maps aren't included. iCloud backups are encrypted, but Apple holds the keys unless Advanced Data Protection is on.")
                }
                Section {
                    // iOS keeps a language per app; the app follows the phone's language until it's changed there.
                    Button {
                        if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                    } label: {
                        LabeledContent("Language", value: Locale.current.localizedString(forLanguageCode: Locale.current.language.languageCode?.identifier ?? "en")?.localizedCapitalized ?? "")
                    }
                    .foregroundStyle(Theme.ink)
                } footer: {
                    Text("Sporløs is in Norwegian and English and follows your phone's language. Change it for this app in iOS Settings.")
                }
            }
            .themedList()
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}

// Newest first. In English: it's for finding out why a walk didn't start by itself.
struct AutoRecordLogView: View {
    let log: AutoRecordLog
    @State private var lines: [String] = []

    var body: some View {
        List(Array(lines.enumerated()), id: \.offset) { _, line in
            Text(verbatim: line)
                .font(.caption.monospaced())
        }
        .themedList()
        .overlay {
            if lines.isEmpty { ContentUnavailableView("Nothing logged yet", systemImage: "list.bullet.rectangle") }
        }
        .navigationTitle("Auto-record log")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if !lines.isEmpty {
                ShareLink(item: log.file)
            }
        }
        .onAppear { lines = log.lines().reversed() }
    }
}

extension AutoRecordPhase {
    var description: String {
        switch self {
        case .atHome: String(localized: "At home")
        case .watching: String(localized: "Left home, checking how you're moving")
        case .autoRecording: String(localized: "Recording")
        case .arrivingHome: String(localized: "Recording the last bit home")
        case .manualRecording: String(localized: "Recording (started by you)")
        case .waitingForHome: String(localized: "Paused until you're home again")
        }
    }
}

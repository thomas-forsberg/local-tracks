import SwiftUI

struct RootView: View {
    let environment: AppEnvironment

    var body: some View {
        @Bindable var navigation = environment.navigation
        TabView(selection: $navigation.tab) {
            Tab("Record", systemImage: "record.circle", value: .record) {
                RecordView(controller: environment.recording, autoRecord: environment.autoRecord, backup: environment.backup, onShowActivities: { navigation.tab = .activities })
            }
            Tab("Activities", systemImage: "list.bullet", value: .activities) {
                ActivitiesView(viewModel: environment.activities)
            }
            Tab("Discover", systemImage: "binoculars", value: .discover) {
                DiscoverView(trails: environment.trails, onShowMaps: { navigation.tab = .maps })
            }
            Tab("Stats", systemImage: "chart.bar", value: .stats) {
                StatsView(viewModel: environment.stats)
            }
            Tab("Maps", systemImage: "map", value: .maps) {
                MapsView(library: environment.maps)
            }
        }
        // Every map in the app shows the downloaded regions.
        .environment(environment.maps)
        .tint(Theme.accent)
        .onOpenURL { environment.navigation.open($0) }
    }
}

// Which tab is showing. Links from the lock-screen card and notifications change it.
@MainActor
@Observable
final class AppNavigation {
    var tab = AppTab.record

    func open(_ url: URL) {
        if url == AppLink.record { tab = .record }
    }
}

enum AppTab: Hashable {
    case record, activities, discover, stats, maps
}

import Shared
import SwiftUI

// One trail: where it goes, how long and hard it is, and how much of it you've covered.
struct TrailDetailView: View {
    let network: TrailNetwork
    let trails: TrailController
    @Environment(MapLibrary.self) private var library: MapLibrary?
    @State private var focus: TrailMapView.FocusRequest

    init(network: TrailNetwork, trails: TrailController) {
        self.network = network
        self.trails = trails
        _focus = State(initialValue: TrailMapView.FocusRequest(bounds: network.bounds))
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                TrailMapView(
                    lines: trails.snapshot.lines,
                    version: trails.version,
                    highlighted: trails.lines(of: network),
                    regions: library?.displayableRegions ?? [],
                    fileURL: { region in library?.fileURL(for: region) ?? URL(fileURLWithPath: "/") },
                    focus: focus
                )
                .frame(height: 320)
                .clipShape(.rect(cornerRadius: 12))
                .overlay(alignment: .bottomLeading) { TrailMapAttribution(trails: trails.attribution) }

                LazyVGrid(columns: [GridItem(.flexible(), alignment: .leading), GridItem(.flexible(), alignment: .leading)], alignment: .leading, spacing: 16) {
                    Fact(title: "Length", value: Formatters.distance(meters: network.lengthMeters))
                    Fact(title: "Explored", value: TrailFormat.percent(network.coveredShare))
                    if let away = network.distanceMeters?.doubleValue {
                        Fact(title: "Distance", value: Formatters.distance(meters: away))
                    }
                    Fact(title: "Mostly", value: TrailFormat.kind(network.kind))
                    if let grade = TrailFormat.mtbGrade(network.mtbScale) {
                        Fact(title: "Hardest MTB grade", value: grade)
                    }
                    if let grade = TrailFormat.hikingGrade(network.sacScale) {
                        Fact(title: "Hardest hiking grade", value: grade)
                    }
                    if let surface = TrailFormat.surface(network.surface) {
                        Fact(title: "Surface", value: surface)
                    }
                }

                if !network.names.isEmpty {
                    VStack(alignment: .leading, spacing: 4) {
                        StatLabel("Named trails")
                        Text(network.names.formatted(.list(type: .and)))
                    }
                    .accessibilityElement(children: .combine)
                }

                Text("Trail data from OpenStreetMap. Which parts you've covered is worked out on your phone, from your own activities.")
                    .font(.caption)
                    .foregroundStyle(Theme.inkSecondary)
            }
            .padding()
        }
        .background(Theme.background)
        .navigationTitle(TrailFormat.title(network))
        .navigationBarTitleDisplayMode(.inline)
    }

    private struct Fact: View {
        let title: LocalizedStringKey
        let value: String

        var body: some View {
            VStack(alignment: .leading, spacing: 2) {
                StatLabel(title)
                Text(value).font(.numbers(24, relativeTo: .title3))
            }
            .accessibilityElement(children: .combine)
        }
    }
}

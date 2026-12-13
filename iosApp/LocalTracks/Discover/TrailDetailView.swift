import Shared
import SwiftUI

// One trail: where it goes, how long and hard it is, and how much of it you've covered.
struct TrailDetailView: View {
    let stretch: TrailStretch
    let trails: TrailController
    @Environment(MapLibrary.self) private var library: MapLibrary?
    @State private var focus: TrailMapView.FocusRequest

    init(stretch: TrailStretch, trails: TrailController) {
        self.stretch = stretch
        self.trails = trails
        _focus = State(initialValue: TrailMapView.FocusRequest(bounds: stretch.bounds))
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                TrailMapView(
                    lines: trails.snapshot.lines,
                    version: trails.version,
                    highlighted: trails.lines(of: stretch),
                    regions: library?.displayableRegions ?? [],
                    fileURL: { region in library?.fileURL(for: region) ?? URL(fileURLWithPath: "/") },
                    focus: focus
                )
                .frame(height: 320)
                .clipShape(.rect(cornerRadius: 12))
                .overlay(alignment: .bottomLeading) { TrailMapAttribution(trails: trails.attribution) }

                LazyVGrid(columns: [GridItem(.flexible(), alignment: .leading), GridItem(.flexible(), alignment: .leading)], alignment: .leading, spacing: 16) {
                    Fact(title: "Length", value: Formatters.distance(meters: stretch.lengthMeters))
                    Fact(title: "Explored", value: TrailFormat.percent(stretch.coveredShare))
                    if let away = stretch.distanceMeters?.doubleValue {
                        Fact(title: "From you", value: Formatters.distance(meters: away))
                    }
                    Fact(title: "Type", value: TrailFormat.kind(stretch.kind))
                    if let grade = TrailFormat.mtbGrade(stretch.mtbScale) {
                        Fact(title: "MTB difficulty", value: grade)
                    }
                    if let grade = TrailFormat.hikingGrade(stretch.sacScale) {
                        Fact(title: "Hiking difficulty", value: grade)
                    }
                    if let surface = TrailFormat.surface(stretch.surface) {
                        Fact(title: "Surface", value: surface)
                    }
                }

                Text("Trail data from OpenStreetMap. Which parts you've covered is worked out on your phone, from your own activities.")
                    .font(.caption)
                    .foregroundStyle(Theme.inkSecondary)
            }
            .padding()
        }
        .background(Theme.background)
        .navigationTitle(TrailFormat.title(stretch))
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

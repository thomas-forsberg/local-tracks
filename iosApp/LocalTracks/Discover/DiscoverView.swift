import Shared
import SwiftUI

// The Discover tab: trails in the downloaded map areas, and which of them you've never been on.
struct DiscoverView: View {
    let trails: TrailController
    var onShowMaps: () -> Void = {}
    @Environment(MapLibrary.self) private var library: MapLibrary?
    @State private var focus: TrailMapView.FocusRequest?

    var body: some View {
        NavigationStack {
            Group {
                if trails.areas.isEmpty {
                    ContentUnavailableView {
                        Label("No map areas yet", systemImage: "map")
                    } description: {
                        Text("Download a map area in the Maps tab, and its trails show up here.")
                    } actions: {
                        Button("Go to Maps", action: onShowMaps)
                            .buttonStyle(.borderedProminent)
                    }
                } else {
                    VStack(spacing: 0) {
                        map
                            .frame(maxHeight: .infinity)
                        list
                            .frame(maxHeight: .infinity)
                    }
                }
            }
            .background(Theme.background)
            .navigationTitle("Discover")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) { TrailFilterMenu(trails: trails) }
            }
            .navigationDestination(for: TrailNetwork.self) { network in
                TrailDetailView(network: network, trails: trails)
            }
        }
        .task {
            trails.sync()
            if !trails.hasLoaded { await trails.reload() }
            if focus == nil { focus = initialFocus }
            await trails.locate()
        }
    }

    private var map: some View {
        TrailMapView(
            lines: trails.snapshot.lines,
            version: trails.version,
            regions: library?.displayableRegions ?? [],
            fileURL: { region in library?.fileURL(for: region) ?? URL(fileURLWithPath: "/") },
            focus: focus
        )
        .overlay(alignment: .bottomLeading) { TrailMapAttribution(trails: trails.attribution) }
        .overlay(alignment: .topLeading) { TrailLegend().padding(8) }
    }

    private var list: some View {
        List {
            if trails.isDownloading {
                HStack(spacing: 12) {
                    ProgressView()
                    if let progress = trails.progress {
                        Text("Getting trails from OpenStreetMap… \(progress.done) of \(progress.total)").foregroundStyle(Theme.inkSecondary)
                    } else {
                        Text("Getting trails from OpenStreetMap…").foregroundStyle(Theme.inkSecondary)
                    }
                }
                .listRowBackground(Theme.surface)
            }
            if let failure = trails.failure {
                VStack(alignment: .leading, spacing: 8) {
                    Text(failure).foregroundStyle(Theme.inkSecondary)
                    Button("Try again") { trails.sync() }
                }
                .listRowBackground(Theme.surface)
            }

            Section("Explored") {
                Button {
                    focus = initialFocus
                } label: {
                    ScoreRow(
                        title: trails.home == nil ? String(localized: "Trails in your map areas") : String(localized: "Within \(Formatters.distance(meters: TrailLibrary.companion.RADIUS_METERS, fractionDigits: 0)) of home"),
                        score: trails.snapshot.score
                    )
                }
                .tint(Theme.ink)
                .listRowBackground(Theme.surface)
            }

            let unexplored = trails.unexplored
            Section(trails.position != nil ? "Unexplored near you" : trails.home != nil ? "Unexplored near home" : "Unexplored trails") {
                if unexplored.isEmpty && trails.hasLoaded && !trails.isDownloading {
                    Text(trails.snapshot.networks.isEmpty ? "No trails here yet." : "You've explored every trail here.")
                        .foregroundStyle(Theme.inkSecondary)
                        .listRowBackground(Theme.surface)
                }
                ForEach(unexplored.prefix(Self.listLimit), id: \.id) { network in
                    NavigationLink(value: network) { TrailRow(network: network) }
                        .listRowBackground(Theme.surface)
                }
            }
        }
        .themedList()
    }

    // Around home, or the map areas without one.
    private var initialFocus: TrailMapView.FocusRequest? {
        if let home = trails.home {
            let radius = TrailLibrary.companion.RADIUS_METERS
            let latitude = radius / 111_195
            let longitude = latitude / cos(home.latitude * .pi / 180)
            return TrailMapView.FocusRequest(bounds: BoundingBox(
                west: home.longitude - longitude, south: home.latitude - latitude,
                east: home.longitude + longitude, north: home.latitude + latitude
            ))
        }
        let areas = trails.areas
        guard !areas.isEmpty else { return nil }
        let boxes = areas.map(\.spec.bounds)
        return TrailMapView.FocusRequest(bounds: BoundingBox(
            west: boxes.map(\.west).min()!,
            south: boxes.map(\.south).min()!,
            east: boxes.map(\.east).max()!,
            north: boxes.map(\.north).max()!
        ))
    }

    private static let listLimit = 100
}

private struct ScoreRow: View {
    let title: String
    let score: TrailScore?

    var body: some View {
        HStack {
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.headline)
                if let score, score.totalMeters > 0 {
                    Text(String(localized: "\(Formatters.distance(meters: score.exploredMeters)) of \(Formatters.distance(meters: score.totalMeters))"))
                        .font(.subheadline)
                        .foregroundStyle(Theme.inkSecondary)
                } else {
                    Text("No trails downloaded yet").font(.subheadline).foregroundStyle(Theme.inkSecondary)
                }
            }
            Spacer()
            if let score, score.totalMeters > 0 {
                Text(TrailFormat.percent(score.share))
                    .font(.numbers(28, relativeTo: .title2))
                    .foregroundStyle(Theme.forest)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

private struct TrailRow: View {
    let network: TrailNetwork

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline) {
                Text(TrailFormat.title(network)).font(.headline)
                Spacer()
                if let away = network.distanceMeters?.doubleValue {
                    Text(TrailFormat.away(meters: away)).font(.subheadline).foregroundStyle(Theme.inkSecondary)
                }
            }
            if let also = TrailFormat.alsoNamed(network) {
                Text(also).font(.subheadline).foregroundStyle(Theme.inkSecondary)
            }
            HStack {
                Text(TrailFormat.details(network))
                // Below that it's usually just where the trail meets one you've walked.
                if network.coveredShare >= 0.1 {
                    Text("·")
                    Text(String(localized: "\(TrailFormat.percent(network.coveredShare)) explored"))
                }
            }
            .font(.subheadline)
            .foregroundStyle(Theme.inkSecondary)
        }
        .accessibilityElement(children: .combine)
    }
}

private struct TrailLegend: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            LegendRow(color: Theme.accent, dashed: true, label: "Not explored")
            LegendRow(color: Theme.forest.opacity(0.55), dashed: false, label: "Explored")
        }
        .font(.caption2)
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .background(.regularMaterial, in: .rect(cornerRadius: 8))
    }

    private struct LegendRow: View {
        let color: Color
        let dashed: Bool
        let label: LocalizedStringKey

        var body: some View {
            HStack(spacing: 6) {
                Path { path in
                    path.move(to: CGPoint(x: 0, y: 1.5))
                    path.addLine(to: CGPoint(x: 18, y: 1.5))
                }
                .stroke(color, style: StrokeStyle(lineWidth: 3, dash: dashed ? [5, 3] : []))
                .frame(width: 18, height: 3)
                Text(label)
            }
        }
    }
}

struct TrailFilterMenu: View {
    @Bindable var trails: TrailController

    var body: some View {
        Menu {
            Picker("Trails", selection: $trails.useForBikes) {
                Text("All trails").tag(false)
                Text("For bikes").tag(true)
            }
            Toggle("Forest roads", isOn: $trails.includeForestRoads)
            if trails.useForBikes {
                Picker("Hardest", selection: $trails.maxMtbScale) {
                    Text("Any difficulty").tag(Int?.none)
                    Text("Up to S1").tag(Int?.some(1))
                    Text("Up to S2").tag(Int?.some(2))
                    Text("Up to S3").tag(Int?.some(3))
                }
            }
        } label: {
            Label("Filter", systemImage: "line.3.horizontal.decrease.circle")
        }
    }
}

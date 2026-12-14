import CoreLocation
import Observation
import Shared

// A trail line ready to draw, worked out off the main actor.
struct DrawnTrailLine: Sendable {
    let osmId: Int64
    let covered: Bool
    let coordinates: [CLLocationCoordinate2D]
}

// What the Discover tab shows for the current filter.
struct TrailSnapshot: @unchecked Sendable {
    var lines: [DrawnTrailLine] = []
    var stretches: [TrailStretch] = []
    // Of everything shown.
    var score: TrailScore?
}

// The trails on the Discover tab: downloads them for the map areas, matches activities against them, and
// keeps a snapshot for the current filter.
@MainActor
@Observable
final class TrailController {
    var useForBikes: Bool {
        didSet { filterChanged(key: Keys.bikes, value: useForBikes) }
    }

    var includeForestRoads: Bool {
        didSet { filterChanged(key: Keys.forestRoads, value: includeForestRoads) }
    }

    // mtb:scale 0–6; nil for any.
    var maxMtbScale: Int? {
        didSet {
            defaults.set(maxMtbScale ?? -1, forKey: Keys.maxMtbScale)
            reloadSoon()
        }
    }

    private(set) var snapshot = TrailSnapshot()
    // Counts reloads, so the map knows when to redraw.
    private(set) var version = 0
    private(set) var hasLoaded = false
    private(set) var isDownloading = false
    // Requests done and to do while downloading.
    private(set) var progress: (done: Int, total: Int)?
    private(set) var failure: String?
    // Used only on the phone, to sort the list.
    private(set) var position: CLLocationCoordinate2D?

    let attribution: String
    @ObservationIgnored private let work: TrailWork
    @ObservationIgnored private let library: TrailLibrary
    @ObservationIgnored private let maps: MapLibrary
    @ObservationIgnored private let defaults: UserDefaults
    @ObservationIgnored private var syncTask: Task<Void, Never>?
    @ObservationIgnored private var reloadTask: Task<Void, Never>?

    init(library: TrailLibrary, regions: MapRegionRepository, maps: MapLibrary, defaults: UserDefaults = .standard) {
        self.library = library
        self.maps = maps
        self.defaults = defaults
        work = TrailWork(library: library, regions: regions)
        attribution = library.attribution
        useForBikes = defaults.bool(forKey: Keys.bikes)
        includeForestRoads = defaults.object(forKey: Keys.forestRoads) as? Bool ?? true
        let max = defaults.object(forKey: Keys.maxMtbScale) as? Int ?? -1
        maxMtbScale = max >= 0 ? max : nil
    }

    var areas: [MapRegion] { maps.areas }

    var unexplored: [TrailStretch] { snapshot.stretches.filter { !$0.isExplored } }

    // Auto-record's home: trails are fetched and shown within TrailLibrary.RADIUS_METERS of it.
    var home: GeoPoint? { library.home }

    func hasTrails(_ region: MapRegion) -> Bool { library.hasTrails(region: region) }

    // Downloads trails for areas that have none (or only old ones), forgets those of deleted areas, then
    // matches activities and reloads. Cheap when there's nothing to do; one run at a time.
    func sync() {
        guard syncTask == nil else { return }
        let needed = maps.areas.contains { library.needsDownload(region: $0) }
        isDownloading = needed
        progress = nil
        if needed { failure = nil }
        syncTask = Task {
            do {
                // Each block's trails show as soon as they arrive, nearest home first.
                try await work.sync { done, total in
                    await MainActor.run { self.progress = (done, total) }
                    await self.reload()
                }
            } catch {
                failure = String(localized: "Couldn't get trails from OpenStreetMap. Check the connection and try again.")
            }
            isDownloading = false
            progress = nil
            await reload()
            syncTask = nil
        }
    }

    // A new activity may cover trails.
    func activitySaved() {
        Task {
            await work.match()
            await reload()
        }
    }

    // Where the phone is, once, to sort the list by distance. Skipped without location permission.
    func locate() async {
        guard position == nil, [.authorizedWhenInUse, .authorizedAlways].contains(CLLocationManager().authorizationStatus) else { return }
        let found = await withTaskGroup(of: CLLocationCoordinate2D?.self) { group in
            group.addTask {
                do {
                    for try await update in CLLocationUpdate.liveUpdates() {
                        if let location = update.location { return location.coordinate }
                    }
                } catch {}
                return nil
            }
            group.addTask {
                try? await Task.sleep(for: .seconds(10))
                return nil
            }
            let first = await group.next() ?? nil
            group.cancelAll()
            return first
        }
        guard let found else { return }
        position = found
        await reload()
    }

    func lines(of stretch: TrailStretch) -> [DrawnTrailLine] {
        let ids = Set(stretch.wayIds.map(\.int64Value))
        return snapshot.lines.filter { ids.contains($0.osmId) }
    }

    func reload() async {
        snapshot = await work.snapshot(bikes: useForBikes, forestRoads: includeForestRoads, maxMtbScale: maxMtbScale, near: position)
        version += 1
        hasLoaded = true
    }

    private func filterChanged(key: String, value: Bool) {
        defaults.set(value, forKey: key)
        reloadSoon()
    }

    private func reloadSoon() {
        reloadTask?.cancel()
        reloadTask = Task { await reload() }
    }

    private enum Keys {
        static let bikes = "trails.bikes"
        static let forestRoads = "trails.forestRoads"
        static let maxMtbScale = "trails.maxMtbScale"
    }
}

// Swift sees the Kotlin library as not Sendable, so it can't be handed to async code from the main actor.
// It is safe to: downloading and matching take turns behind a mutex, on a background dispatcher, and
// reads only query the database.
private final class TrailWork: @unchecked Sendable {
    let library: TrailLibrary
    let regions: MapRegionRepository

    init(library: TrailLibrary, regions: MapRegionRepository) {
        self.library = library
        self.regions = regions
    }

    // Activities are matched with what arrived even when a request fails.
    func sync(progress: @escaping @Sendable (Int, Int) async -> Void) async throws {
        let all = regions.allRegions()
        library.removeSquaresOutside(regions: all)
        let total = Int(library.pendingRequests(regions: all))
        var done = 0
        var failure: Error?
        do {
            while try await library.downloadNext(regions: all).boolValue {
                done += 1
                await progress(done, max(total, done))
            }
        } catch {
            failure = error
        }
        _ = try? await library.matchNewActivities()
        if let failure { throw failure }
    }

    func match() async {
        _ = try? await library.matchNewActivities()
    }

    func snapshot(bikes: Bool, forestRoads: Bool, maxMtbScale: Int?, near: CLLocationCoordinate2D?) async -> TrailSnapshot {
        let filter = TrailFilter(
            use: bikes ? .bike : .all,
            includeForestRoads: forestRoads,
            maxMtbScale: bikes ? maxMtbScale.map { KotlinInt(int: Int32($0)) } : nil
        )
        let lines = (try? await library.lines(filter: filter)) ?? []
        let point = near.map { GeoPoint(latitude: $0.latitude, longitude: $0.longitude) }
        let stretches = (try? await library.stretches(filter: filter, near: point)) ?? []
        let score = try? await library.score(filter: filter)
        return TrailSnapshot(
            lines: lines.map { line in
                DrawnTrailLine(
                    osmId: line.osmId,
                    covered: line.covered,
                    coordinates: line.points.map { CLLocationCoordinate2D(latitude: $0.latitude, longitude: $0.longitude) }
                )
            },
            stretches: stretches,
            score: score
        )
    }
}

import Foundation
import Shared

// Composition root: creates the long-lived objects once and passes them on explicitly (no DI framework).
@MainActor
final class AppEnvironment {
    let repository: ActivityRepository
    let recorder: ActivityRecorder
    let recording: RecordingController
    let activities: ActivitiesViewModel
    let stats: StatsViewModel
    let routes: RouteLibrary
    let mapRegions: MapRegionRepository
    let maps: MapLibrary
    let autoRecord: AutoRecordController
    let autoRecordLog: AutoRecordLog
    let liveActivity: LiveActivityController
    let weather: WeatherController
    let trails: TrailController
    let navigation = AppNavigation()
    let backup: ICloudBackup

    init(
        databaseDirectory: URL,
        stateStore: RecordingStateStore,
        locationSource: LocationSource = CoreLocationSource(),
        barometerSource: BarometerSource = CoreMotionBarometerSource(),
        motionSource: MotionSource = CoreMotionActivitySource(),
        pedometerSource: PedometerSource = CoreMotionPedometerSource(),
        // Defaults to a folder next to the database, for tests.
        mapsDirectory: URL? = nil,
        regionDownloader: ((MapRegionRepository, URL) -> RegionDownloading)? = nil,
        autoRecordSensors: AutoRecordSensors? = nil,
        weatherSource: WeatherSource = MetWeather_iosKt.createIosWeatherSource(),
        trailSource: TrailSource = TrailFiles_iosKt.createIosTrailSource()
    ) {
        let database = Database_iosKt.createIosDatabase(
            directoryPath: databaseDirectory.path(percentEncoded: false),
            fileName: "local-tracks.db"
        )
        repository = ActivityRepository(database: database)
        backup = ICloudBackup(directory: databaseDirectory)
        recorder = ActivityRecorder(repository: repository, stateStore: stateStore)
        recording = RecordingController(
            recorder: recorder,
            locationSource: locationSource,
            barometerSource: barometerSource,
            motionSource: motionSource,
            pedometerSource: pedometerSource
        )
        routes = RouteLibrary(database: database, activities: repository)
        activities = ActivitiesViewModel(repository: repository, routes: routes)
        stats = StatsViewModel(repository: repository, routes: routes)
        mapRegions = MapRegionRepository(database: database)
        let mapsDirectory = mapsDirectory ?? databaseDirectory.appending(path: "Maps", directoryHint: .isDirectory)
        maps = MapLibrary(
            repository: mapRegions,
            directory: mapsDirectory,
            downloader: regionDownloader?(mapRegions, mapsDirectory) ?? KartverketRegionDownloader(repository: mapRegions, directory: mapsDirectory)
        )
        let trails = TrailController(
            library: TrailLibrary(database: database, activities: repository, source: trailSource),
            regions: mapRegions,
            maps: maps
        )
        self.trails = trails
        maps.onAreasChanged = { [weak trails] in trails?.sync() }
        let autoRecordLog = AutoRecordLog(file: databaseDirectory.appending(path: "auto-record-log.txt"))
        self.autoRecordLog = autoRecordLog
        let sensors = autoRecordSensors ?? .live(log: autoRecordLog)
        autoRecord = AutoRecordController(
            store: AutoRecordStore(database: database),
            recording: recording,
            homeMonitor: sensors.homeMonitor,
            motion: sensors.motion,
            pedometer: sensors.pedometer,
            keepAwake: sensors.keepAwake,
            permissions: sensors.permissions,
            notifier: sensors.notifier,
            activities: repository,
            carAudio: sensors.carAudio,
            log: autoRecordLog
        )
        let liveActivity = LiveActivityController(recording: recording)
        self.liveActivity = liveActivity
        recording.onStateChange = { [weak liveActivity] in liveActivity?.recordingChanged() }
        let autoRecord = autoRecord
        let weather = WeatherController(recorder: WeatherRecorder(activities: repository, source: weatherSource)) { autoRecord.settings.home }
        self.weather = weather
        recording.onActivityPoint = { [weak weather] id, fix in weather?.pointRecorded(activityId: id, fix: fix) }
        recording.onSaved = { [weak weather, weak trails] id in
            weather?.saved(activityId: id)
            trails?.activitySaved()
        }
    }

    static func live() throws -> AppEnvironment {
        #if DEBUG
        if let demo = DemoMode.fromLaunchArguments() {
            return try demo.makeEnvironment()
        }
        #endif
        return AppEnvironment(
            databaseDirectory: try DatabaseDirectory.prepare(
                in: DatabaseDirectory.applicationSupport(),
                excludedFromBackup: !ICloudBackup.isIncluded()
            ),
            stateStore: UserDefaultsRecordingStateStore(),
            mapsDirectory: try DatabaseDirectory.prepare(in: DatabaseDirectory.library(), named: "Maps")
        )
    }
}

// Everything auto-record uses from iOS, replaceable in tests.
@MainActor
struct AutoRecordSensors {
    var homeMonitor: HomeMonitoring
    var motion: MotionActivityHistory
    var pedometer: PedometerHistory
    var keepAwake: KeepAwake
    var permissions: AutoRecordPermissions
    var notifier: AutoRecordNotifier
    var carAudio: CarAudio = CarPlayAudio()

    static func live(log: AutoRecordLog) -> AutoRecordSensors {
        AutoRecordSensors(
            homeMonitor: CoreLocationHomeMonitor(log: log),
            motion: CoreMotionActivityHistory(),
            pedometer: CoreMotionPedometerHistory(),
            keepAwake: LocationKeepAwake(),
            permissions: SystemAutoRecordPermissions(),
            notifier: LocalNotifier()
        )
    }
}

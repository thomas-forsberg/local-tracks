import CoreLocation
import Foundation
import Shared
import Testing
@testable import LocalTracks

struct FormattingTests {
    private let english = Locale(identifier: "en_US")

    @Test(arguments: [(5.0, "0:05"), (2640.0, "44:00"), (5530.9, "1:32:10")])
    func clock(seconds: Double, expected: String) {
        #expect(Formatters.clock(seconds: seconds) == expected)
    }

    @Test func shortDurationRoundsToMinutes() {
        #expect(Formatters.shortDuration(seconds: 2640, locale: english) == "44 min")
        #expect(Formatters.shortDuration(seconds: 5520, locale: english) == "1 hr, 32 min")
        #expect(Formatters.shortDuration(seconds: 9.4, locale: english) == "9 sec")
    }

    @Test func caloriesAreWholeKilocalories() {
        #expect(Formatters.calories(kcal: 245, locale: english) == "245 kcal")
    }

    @Test func caloriesNeedTheWeightAndTheActivitysEnergy() {
        let energy = ActiveEnergy(kcalPerKg: 2.5, fixedKcal: 10)
        #expect(BodyWeight.kcal(energy, weightKilograms: 80) == 210)
        #expect(BodyWeight.kcal(energy, weightKilograms: 0) == nil)
        #expect(BodyWeight.kcal(nil, weightKilograms: 80) == nil)
    }

    @Test func averagePowerIsForRidesWithAWeight() {
        // 25 km/h on the flat for an hour.
        let energy = EnergyKt.pieceEnergy(sport: .cycling, meters: 25_000, seconds: 3600, climbMeters: 0)
        let totals = ActivityTotals.companion.ofSeconds(activeTimeSeconds: 3600, distanceMeters: 25_000, pointCount: 2, elevationGainMeters: 0, movingTimeSeconds: 3600, stepCount: nil)
        let ride = ActivitySummary(id: 1, sport: .cycling, startedAt: .from(.now), finishedAt: .from(.now), totals: totals, autoStarted: false, leadIn: nil, activeEnergy: energy, suspectedCar: false)

        #expect(BodyWeight.averageWatts(ride, weightKilograms: 80) == 121)
        #expect(BodyWeight.averageWatts(ride, weightKilograms: 0) == nil)
        let hike = ActivitySummary(id: 2, sport: .hiking, startedAt: .from(.now), finishedAt: .from(.now), totals: totals, autoStarted: false, leadIn: nil, activeEnergy: energy, suspectedCar: false)
        #expect(BodyWeight.averageWatts(hike, weightKilograms: 80) == nil)
        #expect(Formatters.watts(121) == "121 W")
    }

    @Test func paceIsMinutesPerKilometre() {
        #expect(Formatters.pace(metersPerSecond: 1000.0 / 631) == "10:31 /km")
        #expect(Formatters.pace(metersPerSecond: 1000.0 / 300) == "5:00 /km")
    }

    @Test func paceIsBlankWhenStandingStillOrUnknown() {
        #expect(Formatters.pace(metersPerSecond: 0.1) == "–")
        #expect(Formatters.pace(metersPerSecond: nil) == "–")
    }

    @Test func cyclingShowsSpeedWhileRunningAndHikingShowPace() {
        #expect(Formatters.speedOrPace(metersPerSecond: 5, for: .cycling) == Formatters.speed(metersPerSecond: 5))
        #expect(Formatters.speedOrPace(metersPerSecond: 5, for: .running) == "3:20 /km")
        #expect(Sport.hiking.averageSpeedTitle == "Avg pace")
        #expect(Sport.cycling.averageSpeedTitle == "Avg speed")
    }

    @Test func compactDurationsFitOnACard() {
        #expect(Formatters.compactDuration(seconds: 27) == "27 s")
        #expect(Formatters.compactDuration(seconds: 44 * 60) == "44 min")
        #expect(Formatters.compactDuration(seconds: 92 * 60) == "1:32 h")
    }

    @Test func stepsAreGroupedForTheLocale() {
        #expect(Formatters.steps(4213, locale: Locale(identifier: "en_US")) == "4,213")
    }

    private func reading(_ celsius: Double, wind: Double, gust: Double?, from degrees: Double) -> WeatherReading {
        WeatherReading(forecastTime: .from(.now), temperatureCelsius: celsius, windSpeedMetersPerSecond: wind, windGustMetersPerSecond: gust.map(KotlinDouble.init(value:)), windFromDegrees: degrees)
    }

    @Test func weatherShowsStartAndEndWhenTheyDiffer() {
        let weather = ActivityWeather(start: reading(3.6, wind: 2.8, gust: 6.2, from: 220), end: reading(7.1, wind: 5.4, gust: 9, from: 265))

        #expect(WeatherFormat.temperature(weather, locale: english) == "4 → 7 °C")
        #expect(WeatherFormat.wind(weather, locale: english) == "3 → 5 m/s")
        #expect(WeatherFormat.windDetail(weather, locale: english) == "SW → W, gusts 6 → 9 m/s")
    }

    @Test func weatherShowsOneValueWhenTheyRoundTheSameOrOnlyOneWasFetched() {
        let same = ActivityWeather(start: reading(-0.4, wind: 3.2, gust: nil, from: 10), end: reading(0.3, wind: 2.9, gust: nil, from: 350))
        #expect(WeatherFormat.temperature(same, locale: english) == "0 °C")
        #expect(WeatherFormat.wind(same, locale: english) == "3 m/s")
        #expect(WeatherFormat.windDetail(same, locale: english) == "N")

        let endOnly = ActivityWeather(start: nil, end: reading(-12.2, wind: 1, gust: 4, from: 135))
        #expect(WeatherFormat.temperature(endOnly, locale: english) == "-12 °C")
        #expect(WeatherFormat.windDetail(endOnly, locale: english) == "SE, gusts 4 m/s")
        #expect(WeatherFormat.temperature(ActivityWeather(start: nil, end: nil)) == nil)
    }

    @Test func markersOverlapWhenCloserThanOneMarkerOnScreen() {
        #expect(RouteMapView.Coordinator.markersOverlap(CGPoint(x: 100, y: 100), CGPoint(x: 110, y: 105)))
        #expect(!RouteMapView.Coordinator.markersOverlap(CGPoint(x: 100, y: 100), CGPoint(x: 100, y: 130)))
    }

    @Test func chartDomainHasAMinimumSpanSoSteadySpeedsLookSteady() {
        #expect(SpeedChart.domain(for: [20.0, 20.4], minimumSpan: 10, floor: 0) == 15.2...25.2)
        #expect(SpeedChart.domain(for: [2.0, 3.0], minimumSpan: 10, floor: 0) == 0...7.5)
        #expect(SpeedChart.domain(for: [5.0, 30.0], minimumSpan: 10, floor: 0) == 5...30)
    }

    @Test func paceAxisLabelsAreMinutesAndSeconds() {
        #expect(SpeedChart.minutesAndSeconds(5.45) == "5:27")
    }
}

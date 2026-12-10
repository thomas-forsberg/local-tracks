import Foundation
import Shared

// One reading per column, start and end of the activity; "–" where it wasn't fetched.
enum WeatherFormat {
    static func temperature(_ reading: WeatherReading?, locale: Locale = .current) -> String {
        guard let reading else { return "–" }
        return "\(whole(reading.temperatureCelsius, locale: locale)) °C"
    }

    // "2 (4) m/s SW": average wind, gusts in parentheses, and where it blows from.
    static func wind(_ reading: WeatherReading?, locale: Locale = .current) -> String {
        guard let reading else { return "–" }
        let speed = whole(reading.windSpeedMetersPerSecond, locale: locale)
        let gust = reading.windGustMetersPerSecond.map { " (\(whole($0.doubleValue, locale: locale)))" } ?? ""
        return "\(speed)\(gust) m/s \(compass(reading.windFromDegrees))"
    }

    // Where the wind blows from, to the nearest of eight directions.
    static func compass(_ degrees: Double) -> String {
        let names = [
            String(localized: "N", comment: "Compass direction: north"),
            String(localized: "NE", comment: "Compass direction: northeast"),
            String(localized: "E", comment: "Compass direction: east"),
            String(localized: "SE", comment: "Compass direction: southeast"),
            String(localized: "S", comment: "Compass direction: south"),
            String(localized: "SW", comment: "Compass direction: southwest"),
            String(localized: "W", comment: "Compass direction: west"),
            String(localized: "NW", comment: "Compass direction: northwest"),
        ]
        let index = Int((degrees / 45).rounded()) % 8
        return names[(index + 8) % 8]
    }

    private static func whole(_ value: Double, locale: Locale) -> String {
        Int(value.rounded()).formatted(.number.locale(locale))
    }
}

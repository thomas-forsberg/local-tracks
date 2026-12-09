import Foundation
import Shared

// Start and end as "4 → 7 °C"; one value when they're the same once rounded, or only one was fetched.
enum WeatherFormat {
    static func temperature(_ weather: ActivityWeather, locale: Locale = .current) -> String? {
        range(weather.start?.temperatureCelsius, weather.end?.temperatureCelsius, locale: locale).map { "\($0) °C" }
    }

    static func wind(_ weather: ActivityWeather, locale: Locale = .current) -> String? {
        range(weather.start?.windSpeedMetersPerSecond, weather.end?.windSpeedMetersPerSecond, locale: locale).map { "\($0) m/s" }
    }

    // "SW → W, gusts 6 → 9 m/s".
    static func windDetail(_ weather: ActivityWeather, locale: Locale = .current) -> String? {
        let directions = [weather.start, weather.end].compactMap { $0.map { compass($0.windFromDegrees) } }
        let direction = Set(directions).count > 1 ? directions.joined(separator: " → ") : directions.first
        let gusts = range(weather.start?.windGustMetersPerSecond?.doubleValue, weather.end?.windGustMetersPerSecond?.doubleValue, locale: locale)
            .map { String(localized: "gusts \($0) m/s") }
        let parts = [direction, gusts].compactMap(\.self)
        return parts.isEmpty ? nil : parts.joined(separator: ", ")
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

    private static func range(_ start: Double?, _ end: Double?, locale: Locale) -> String? {
        let values = [start, end].compactMap { $0.map { Int($0.rounded()) } }
        guard let first = values.first else { return nil }
        let number = { (value: Int) in value.formatted(.number.locale(locale)) }
        if let last = values.last, last != first { return "\(number(first)) → \(number(last))" }
        return number(first)
    }
}

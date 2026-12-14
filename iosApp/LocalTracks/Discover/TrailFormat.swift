import Foundation
import Shared

// How trails are described in the Discover tab.
enum TrailFormat {
    // Named after its longest named trail.
    static func title(_ network: TrailNetwork) -> String {
        network.name ?? String(localized: "Unnamed trails")
    }

    // Its other named trails: "Also Blåløypa, Bergstien".
    static func alsoNamed(_ network: TrailNetwork, limit: Int = 3) -> String? {
        let others = Array(network.names.dropFirst().prefix(limit))
        guard !others.isEmpty else { return nil }
        let list = others.formatted(.list(type: .and))
        return network.names.count - 1 > limit ? String(localized: "Also \(list) and more") : String(localized: "Also \(list)")
    }

    static func kind(_ kind: TrailKind) -> String {
        switch kind {
        case .path: String(localized: "Path")
        case .track: String(localized: "Forest road")
        case .footway: String(localized: "Footway")
        case .bridleway: String(localized: "Bridleway")
        }
    }

    // OSM mtb:scale "2+" → "S2+".
    static func mtbGrade(_ scale: String?) -> String? {
        scale.map { "S\($0)" }
    }

    // OSM sac_scale, as the T1–T6 grades hikers know from signs.
    static func hikingGrade(_ scale: String?) -> String? {
        switch scale {
        case "hiking": "T1"
        case "mountain_hiking": "T2"
        case "demanding_mountain_hiking": "T3"
        case "alpine_hiking": "T4"
        case "demanding_alpine_hiking": "T5"
        case "difficult_alpine_hiking": "T6"
        default: nil
        }
    }

    static func surface(_ value: String?) -> String? {
        guard let value else { return nil }
        return switch value {
        case "asphalt", "paved", "concrete": String(localized: "Paved")
        case "gravel", "fine_gravel", "compacted": String(localized: "Gravel")
        case "ground", "dirt", "earth", "mud": String(localized: "Dirt")
        case "grass": String(localized: "Grass")
        case "rock", "stone", "bare_rock": String(localized: "Rock")
        case "wood": String(localized: "Boardwalk")
        case "sand": String(localized: "Sand")
        default: value.replacingOccurrences(of: "_", with: " ").capitalized
        }
    }

    // "1.2 km · S2 · Gravel".
    static func details(_ network: TrailNetwork, locale: Locale = .current) -> String {
        [
            Formatters.distance(meters: network.lengthMeters, locale: locale),
            mtbGrade(network.mtbScale) ?? hikingGrade(network.sacScale),
            surface(network.surface),
        ].compactMap { $0 }.joined(separator: " · ")
    }

    static func away(meters: Double, locale: Locale = .current) -> String {
        String(localized: "\(Formatters.distance(meters: meters, locale: locale)) away")
    }

    static func percent(_ share: Double, locale: Locale = .current) -> String {
        share.formatted(.percent.precision(.fractionLength(0)).locale(locale))
    }
}

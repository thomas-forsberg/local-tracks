import Foundation
import Shared
import Testing
@testable import LocalTracks

struct TrailFormatTests {
    private let english = Locale(identifier: "en_US")

    private func network(name: String? = nil, kind: TrailKind = .path, mtb: String? = nil, sac: String? = nil, surface: String? = nil) -> TrailNetwork {
        TrailNetwork(
            id: 1, names: name.map { [$0] } ?? [], kind: kind, lengthMeters: 1234, coveredMeters: 0, sacScale: sac, mtbScale: mtb, surface: surface,
            wayIds: [1], bounds: BoundingBox(west: 10.7, south: 59.9, east: 10.8, north: 60.0), distanceMeters: nil
        )
    }

    @Test func unnamedNetworksSayTheyHaveNoName() {
        #expect(TrailFormat.title(network(name: "Kyststien")) == "Kyststien")
        #expect(TrailFormat.title(network(kind: .track)) == String(localized: "Unnamed trails"))
    }

    @Test func detailsShowLengthGradeAndSurface() {
        #expect(TrailFormat.details(network(mtb: "2+", surface: "fine_gravel"), locale: english) == "1.23 km · S2+ · \(String(localized: "Gravel"))")
        #expect(TrailFormat.details(network(sac: "mountain_hiking"), locale: english) == "1.23 km · T2")
        #expect(TrailFormat.details(network(surface: "wood_chips"), locale: english) == "1.23 km · Wood Chips")
    }

    @Test func otherNamedTrailsAreListed() {
        let many = TrailNetwork(
            id: 1, names: ["Kyststien", "Blåløypa", "Bergstien", "Utsikten", "Gamle Kongsvei"], kind: .path, lengthMeters: 5000, coveredMeters: 0,
            sacScale: nil, mtbScale: nil, surface: nil, wayIds: [1], bounds: BoundingBox(west: 10.7, south: 59.9, east: 10.8, north: 60.0), distanceMeters: nil
        )
        #expect(TrailFormat.alsoNamed(many)?.contains("Utsikten") == true)
        #expect(TrailFormat.alsoNamed(many)?.contains("Gamle Kongsvei") == false)
        #expect(TrailFormat.alsoNamed(network(name: "Kyststien")) == nil)
    }

    @Test func hikingGradesFollowTheSacScale() {
        #expect(TrailFormat.hikingGrade("hiking") == "T1")
        #expect(TrailFormat.hikingGrade("difficult_alpine_hiking") == "T6")
        #expect(TrailFormat.hikingGrade("unknown") == nil)
    }
}

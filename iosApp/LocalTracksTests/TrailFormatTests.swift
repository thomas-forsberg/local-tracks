import Foundation
import Shared
import Testing
@testable import LocalTracks

struct TrailFormatTests {
    private let english = Locale(identifier: "en_US")

    private func stretch(name: String? = nil, kind: TrailKind = .path, mtb: String? = nil, sac: String? = nil, surface: String? = nil) -> TrailStretch {
        TrailStretch(
            id: 1, name: name, kind: kind, lengthMeters: 1234, coveredMeters: 0, sacScale: sac, mtbScale: mtb, surface: surface,
            wayIds: [1], bounds: BoundingBox(west: 10.7, south: 59.9, east: 10.8, north: 60.0), distanceMeters: nil
        )
    }

    @Test func unnamedTrailsAreCalledByTheirKind() {
        #expect(TrailFormat.title(stretch(name: "Kyststien")) == "Kyststien")
        #expect(TrailFormat.title(stretch(kind: .track)) == String(localized: "Forest road"))
    }

    @Test func detailsShowLengthGradeAndSurface() {
        #expect(TrailFormat.details(stretch(mtb: "2+", surface: "fine_gravel"), locale: english) == "1.23 km · S2+ · \(String(localized: "Gravel"))")
        #expect(TrailFormat.details(stretch(sac: "mountain_hiking"), locale: english) == "1.23 km · T2")
        #expect(TrailFormat.details(stretch(surface: "wood_chips"), locale: english) == "1.23 km · Wood Chips")
    }

    @Test func hikingGradesFollowTheSacScale() {
        #expect(TrailFormat.hikingGrade("hiking") == "T1")
        #expect(TrailFormat.hikingGrade("difficult_alpine_hiking") == "T6")
        #expect(TrailFormat.hikingGrade("unknown") == nil)
    }
}

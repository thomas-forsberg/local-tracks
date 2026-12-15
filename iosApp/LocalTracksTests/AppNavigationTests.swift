import Foundation
import Testing
@testable import LocalTracks

@MainActor
struct AppNavigationTests {
    @Test func theRecordLinkOpensTheRecordTab() {
        let navigation = AppNavigation()
        navigation.tab = .stats

        navigation.open(URL(string: "sporlos://elsewhere")!)
        #expect(navigation.tab == .stats)
        navigation.open(AppLink.record)
        #expect(navigation.tab == .record)
    }
}

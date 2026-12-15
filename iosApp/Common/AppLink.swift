import Foundation

// Links into the app, for the lock-screen card and notifications.
enum AppLink {
    static let scheme = "sporlos"
    static let record = URL(string: "\(scheme)://record")!
}

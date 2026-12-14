import MapLibre
import Shared
import SwiftUI

// Trails over the downloaded maps: the ones still to explore in the accent colour, the covered parts
// faded, and an optional highlighted network on top.
struct TrailMapView: UIViewRepresentable {
    let lines: [DrawnTrailLine]
    // Changes whenever `lines` does, so they're only rebuilt then.
    let version: Int
    var highlighted: [DrawnTrailLine] = []
    let regions: [MapRegion]
    let fileURL: (MapRegion) -> URL
    // Where the camera starts; a new id moves it again.
    var focus: FocusRequest?

    struct FocusRequest: Equatable {
        let id = UUID()
        let bounds: BoundingBox
    }

    func makeCoordinator() -> Coordinator {
        Coordinator()
    }

    func makeUIView(context: Context) -> MLNMapView {
        let styleURL = Bundle.main.url(forResource: "route-style", withExtension: "json")!
        let mapView = MLNMapView(frame: .zero, styleURL: styleURL)
        mapView.delegate = context.coordinator
        mapView.logoView.isHidden = true
        mapView.attributionButton.isHidden = true // shown in SwiftUI instead
        mapView.compassView.isHidden = true
        mapView.isRotateEnabled = false
        mapView.isPitchEnabled = false
        return mapView
    }

    func updateUIView(_ mapView: MLNMapView, context: Context) {
        context.coordinator.colorScheme = context.environment.colorScheme
        context.coordinator.parent = self
        context.coordinator.render(on: mapView)
    }

    fileprivate static func show(_ box: BoundingBox, on mapView: MLNMapView, animated: Bool) {
        let bounds = MLNCoordinateBounds(
            sw: CLLocationCoordinate2D(latitude: box.south, longitude: box.west),
            ne: CLLocationCoordinate2D(latitude: box.north, longitude: box.east)
        )
        mapView.setVisibleCoordinateBounds(bounds, edgePadding: UIEdgeInsets(top: 32, left: 32, bottom: 32, right: 32), animated: animated, completionHandler: nil)
    }

    @MainActor
    final class Coordinator: NSObject {
        var parent: TrailMapView?
        // The focus request last shown; a new one moves the camera once the map has a size and a style.
        private var focused: FocusRequest?
        var colorScheme: ColorScheme = .light
        // Rebuilding thousands of features on every SwiftUI update would be slow: only when they change.
        private var drawnVersion = -1
        private var drawnHighlight: [Int64] = []

        func render(on mapView: MLNMapView) {
            guard let parent, let style = mapView.style else { return }
            if let focus = parent.focus, focus != focused, mapView.bounds.width > 0 {
                TrailMapView.show(focus.bounds, on: mapView, animated: focused != nil)
                focused = focus
            }
            OfflineMapLayers.apply(parent.regions, fileURL: parent.fileURL, to: style, below: "trails-covered")
            let background = style.layer(withIdentifier: "background") as? MLNBackgroundStyleLayer
            background?.backgroundColor = NSExpression(forConstantValue: UIColor(rgb: colorScheme == .dark ? 0x12201F : 0xEFE8DA))

            let lines = parent.lines
            if parent.version != drawnVersion || style.source(withIdentifier: "trails-open") == nil {
                drawnVersion = parent.version
                setLines(lines.filter(\.covered), id: "trails-covered", in: style) { source in
                    let line = MLNLineStyleLayer(identifier: "trails-covered", source: source)
                    line.lineColor = NSExpression(forConstantValue: UIColor(Theme.forest))
                    line.lineOpacity = NSExpression(forConstantValue: 0.55)
                    line.lineWidth = NSExpression(forConstantValue: 3)
                    line.lineCap = NSExpression(forConstantValue: "round")
                    return line
                }
                setLines(lines.filter { !$0.covered }, id: "trails-open", in: style) { source in
                    let line = MLNLineStyleLayer(identifier: "trails-open", source: source)
                    line.lineColor = NSExpression(forConstantValue: UIColor(Theme.accent))
                    line.lineWidth = NSExpression(forConstantValue: 3)
                    line.lineDashPattern = NSExpression(forConstantValue: [2, 1])
                    return line
                }
            }
            // The highlighted network keeps the two colours: what's left in orange, what's covered in green.
            let highlightIds = parent.highlighted.map(\.osmId)
            if highlightIds != drawnHighlight || style.source(withIdentifier: "trails-highlight-open") == nil {
                drawnHighlight = highlightIds
                for (id, covered, color) in [("trails-highlight-covered", true, Theme.forest), ("trails-highlight-open", false, Theme.accent)] {
                    setLines(parent.highlighted.filter { $0.covered == covered }, id: id, in: style) { source in
                        let line = MLNLineStyleLayer(identifier: id, source: source)
                        line.lineColor = NSExpression(forConstantValue: UIColor(color))
                        line.lineWidth = NSExpression(forConstantValue: 6)
                        line.lineCap = NSExpression(forConstantValue: "round")
                        line.lineJoin = NSExpression(forConstantValue: "round")
                        return line
                    }
                }
            }
        }

        private func setLines(_ lines: [DrawnTrailLine], id: String, in style: MLNStyle, layer: (MLNSource) -> MLNStyleLayer) {
            let polylines = lines.filter { $0.coordinates.count > 1 }.map { line in
                MLNPolylineFeature(coordinates: line.coordinates, count: UInt(line.coordinates.count))
            }
            let shape = MLNMultiPolylineFeature(polylines: polylines)
            if let source = style.source(withIdentifier: id) as? MLNShapeSource {
                source.shape = shape
            } else {
                let source = MLNShapeSource(identifier: id, shape: shape)
                style.addSource(source)
                style.addLayer(layer(source))
            }
        }
    }
}

extension TrailMapView.Coordinator: @preconcurrency MLNMapViewDelegate {
    func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
        render(on: mapView)
    }
}

// The trail map's credits: Kartverket for the map, OpenStreetMap for the trails.
struct TrailMapAttribution: View {
    let trails: String

    var body: some View {
        Text(verbatim: "\(OfflineMapLayers.attribution) · \(trails)")
            .font(.caption2)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(.regularMaterial, in: .capsule)
            .padding(8)
    }
}

import SwiftUI
import PDFKit

struct WorkspaceView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.openPDF) private var openPDF

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    if let doc = model.document {
                        PagePlacementView(doc: doc)
                            .id(model.pageIndex) // a new page starts unzoomed
                        PageSwitcher(doc: doc)
                        Text(L("place_hint"))
                            .font(.footnote).foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                    }
                    CertificateCard()
                    AccentPicker()
                    VStack(spacing: 0) {
                        OptionRow(icon: "clock.badge.checkmark", title: L("timestamp_title"), text: L("timestamp_body"), isOn: $model.useTimestamp)
                        Divider().padding(.leading, 56)
                        OptionRow(icon: "archivebox", title: L("ltv_title"), text: L("ltv_body"), isOn: $model.useLTV)
                    }
                    .card()
                    Button {
                        Task { await model.sign() }
                    } label: {
                        HStack(spacing: 10) {
                            if model.busy { ProgressView().tint(.white) } else { Image(systemName: "signature") }
                            Text(model.busy ? L("status_signing") : L("sign_document"))
                        }
                        .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(PrimaryButtonStyle())
                    .disabled(model.selectedIdentity == nil || model.busy)
                }
                .padding(16)
                .frame(maxWidth: 640)
                .frame(maxWidth: .infinity)
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle(model.document?.name ?? "")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button { model.closeDocument() } label: { Image(systemName: "xmark") }
                        .accessibilityLabel(L("close_document"))
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        Button { model.verifyCurrent() } label: { Label(L("check_signatures"), systemImage: "checkmark.shield") }
                        Button(action: openPDF) { Label(L("open_another"), systemImage: "doc") }
                        Button { model.showCertificates = true } label: { Label(L("certificates"), systemImage: "person.text.rectangle") }
                    } label: { Image(systemName: "ellipsis.circle") }
                }
            }
        }
    }
}

/// The page with a draggable, resizable signature box on top. Pinch to zoom, drag with one
/// finger to pan while zoomed, double-tap to zoom in or back out. The box lives in unzoomed page
/// fractions and the zoom is only a visual transform, so its PDF coordinates don't depend on it.
struct PagePlacementView: View {
    @EnvironmentObject var model: AppModel
    let doc: OpenedDocument
    @State private var dragStart: CGRect?
    /// Zoom factor and top-left offset (in view points) of the zoomed page.
    @State private var zoom: CGFloat = 1
    @State private var offset: CGSize = .zero
    @State private var pinchStart: (zoom: CGFloat, offset: CGSize)?
    @State private var panStart: CGSize?
    @State private var viewSize: CGSize = .zero
    /// Page render resolution: follows the zoom once a pinch ends, so text stays sharp.
    @State private var renderScale: CGFloat = 1

    private static let maxZoom: CGFloat = 5
    private static let doubleTapZoom: CGFloat = 2.5
    private var zoomed: Bool { zoom > 1.01 }

    var body: some View {
        let g = doc.geometries[model.pageIndex]
        let aspect = g.displayWidth / max(g.displayHeight, 1)
        let z = zoom
        PageImage(page: doc.pdf.page(at: model.pageIndex), renderScale: renderScale)
            .aspectRatio(aspect, contentMode: .fit)
            .background(.white)
            .overlay {
                GeometryReader { geo in
                    let size = geo.size
                    let b = model.box
                    let frame = CGRect(x: b.minX * size.width, y: b.minY * size.height, width: b.width * size.width, height: b.height * size.height)
                    Color.clear.contentShape(Rectangle())
                        .onTapGesture(count: 2) { p in
                            // p is in page coordinates; zoom around where it shows on screen.
                            if zoomed { setZoom(1, offset: .zero) } else {
                                zoomAround(CGPoint(x: p.x * zoom + offset.width, y: p.y * zoom + offset.height),
                                           from: (zoom, offset), to: Self.doubleTapZoom)
                            }
                            settleRenderScale()
                        }
                        .onTapGesture { p in
                            // Tap places the box centred on the tap.
                            var nb = model.box
                            nb.origin = CGPoint(x: p.x / size.width - nb.width / 2, y: p.y / size.height - nb.height / 2)
                            model.box = clamp(nb)
                        }
                    StampPreview(width: frame.width, height: frame.height)
                        .frame(width: frame.width, height: frame.height)
                        .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(Color(rgb: model.accent), style: StrokeStyle(lineWidth: 1.5 / z, dash: [5 / z, 3 / z])))
                        .contentShape(Rectangle())
                        .gesture(DragGesture(minimumDistance: 1)
                            .onChanged { v in
                                let start = dragStart ?? model.box
                                dragStart = start
                                var nb = start
                                nb.origin.x += v.translation.width / size.width
                                nb.origin.y += v.translation.height / size.height
                                model.box = clamp(nb)
                            }
                            .onEnded { _ in dragStart = nil })
                        .position(x: frame.midX, y: frame.midY)
                        .accessibilityLabel(L("signature_box"))
                    // The handle keeps its on-screen size at any zoom so it stays easy to grab.
                    Circle()
                        .fill(Color(rgb: model.accent))
                        .overlay(Circle().stroke(.white, lineWidth: 2 / z))
                        .frame(width: 22 / z, height: 22 / z)
                        .shadow(radius: 2 / z)
                        .frame(width: 44 / z, height: 44 / z) // comfortable touch target
                        .contentShape(Rectangle())
                        .gesture(DragGesture(minimumDistance: 1)
                            .onChanged { v in
                                let start = dragStart ?? model.box
                                dragStart = start
                                var nb = start
                                nb.size.width = max(0.12, start.width + v.translation.width / size.width)
                                nb.size.height = max(0.03, start.height + v.translation.height / size.height)
                                model.box = clamp(nb)
                            }
                            .onEnded { _ in dragStart = nil })
                        .position(x: frame.maxX, y: frame.maxY)
                        .accessibilityLabel(L("resize_handle"))
                }
            }
            .scaleEffect(zoom, anchor: .topLeading)
            .offset(offset)
            .background {
                GeometryReader { geo in
                    Color.clear
                        .onAppear { viewSize = geo.size }
                        .onChange(of: geo.size) { _, new in viewSize = new }
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 4))
            .contentShape(Rectangle())
            .simultaneousGesture(MagnifyGesture()
                .onChanged { v in
                    let start = pinchStart ?? (zoom, offset)
                    pinchStart = start
                    let anchor = CGPoint(x: v.startAnchor.x * viewSize.width, y: v.startAnchor.y * viewSize.height)
                    zoomAround(anchor, from: start, to: start.zoom * v.magnification)
                }
                .onEnded { _ in pinchStart = nil; settleRenderScale() })
            // One-finger pan only while zoomed; unzoomed, the drag scrolls the screen as before.
            // The stamp and handle gestures sit on subviews and take precedence over this one.
            .gesture(DragGesture(minimumDistance: 8)
                .onChanged { v in
                    guard pinchStart == nil else { return }
                    let start = panStart ?? offset
                    panStart = start
                    setZoom(zoom, offset: CGSize(width: start.width + v.translation.width, height: start.height + v.translation.height))
                }
                .onEnded { _ in panStart = nil },
                including: zoomed ? .all : .subviews)
            .shadow(color: .black.opacity(0.12), radius: 10, y: 4)
            .overlay(alignment: .topTrailing) {
                if zoomed {
                    Button { withAnimation(.snappy) { setZoom(1, offset: .zero) }; settleRenderScale() } label: {
                        Image(systemName: "arrow.down.right.and.arrow.up.left")
                            .font(.subheadline.weight(.semibold))
                            .frame(width: 36, height: 36)
                            .background(.regularMaterial, in: Circle())
                    }
                    .padding(8)
                    .accessibilityLabel(L("reset_zoom"))
                }
            }
            .padding(.horizontal, 8)
            .frame(maxHeight: 520)
    }

    /// Zooms to `target` keeping the page point under `anchor` (view points) where it is.
    private func zoomAround(_ anchor: CGPoint, from start: (zoom: CGFloat, offset: CGSize), to target: CGFloat) {
        let newZoom = min(max(target, 1), Self.maxZoom)
        let px = (anchor.x - start.offset.width) / start.zoom
        let py = (anchor.y - start.offset.height) / start.zoom
        setZoom(newZoom, offset: CGSize(width: anchor.x - px * newZoom, height: anchor.y - py * newZoom))
    }

    /// Applies zoom and offset, keeping the page covering the whole view.
    private func setZoom(_ newZoom: CGFloat, offset newOffset: CGSize) {
        zoom = newZoom
        offset = CGSize(
            width: min(0, max(viewSize.width * (1 - newZoom), newOffset.width)),
            height: min(0, max(viewSize.height * (1 - newZoom), newOffset.height)))
    }

    private func settleRenderScale() {
        renderScale = zoom >= 2.5 ? 3 : zoom > 1.2 ? 2 : 1
    }

    private func clamp(_ r: CGRect) -> CGRect {
        var r = r
        r.size.width = min(r.width, 1); r.size.height = min(r.height, 1)
        r.origin.x = min(max(0, r.minX), 1 - r.width)
        r.origin.y = min(max(0, r.minY), 1 - r.height)
        return r
    }
}

/// Renders a PDF page (honouring its rotation) to an image.
struct PageImage: View {
    let page: PDFPage?
    /// Extra resolution for a zoomed-in view (1 = the view's own size).
    var renderScale: CGFloat = 1
    @State private var image: UIImage?

    var body: some View {
        GeometryReader { geo in
            ZStack {
                Color.white
                if let image { Image(uiImage: image).resizable().interpolation(.high) }
            }
            .task(id: TaskKey(page: page.map { ObjectIdentifier($0) }, width: Int(geo.size.width), renderScale: renderScale)) {
                guard let page, geo.size.width > 0 else { return }
                // Cap the bitmap at about 3000 px wide so a 3x zoom on an iPad stays within memory.
                let scale = min(UITraitCollection.current.displayScale * renderScale, 3000 / geo.size.width)
                let target = CGSize(width: geo.size.width * scale, height: geo.size.height * scale)
                image = page.thumbnail(of: target, for: .cropBox)
            }
        }
    }

    private struct TaskKey: Hashable { let page: ObjectIdentifier?; let width: Int; let renderScale: CGFloat }
}

/// SwiftUI approximation of the stamp drawn into the PDF, for live placement.
struct StampPreview: View {
    @EnvironmentObject var model: AppModel
    let width: CGFloat
    let height: CGFloat

    var body: some View {
        let accent = Color(rgb: model.accent)
        let pad = max(min(height * 0.16, 12), 2)
        let badge = min(height - 2 * pad, height * 0.42, 26)
        HStack(spacing: pad * 0.8) {
            if width >= height * 1.8 && badge >= 6 {
                Circle().fill(accent)
                    .overlay(Image(systemName: "checkmark").font(.system(size: badge * 0.5, weight: .heavy)).foregroundStyle(.white))
                    .frame(width: badge, height: badge)
            }
            VStack(alignment: .leading, spacing: 1) {
                Text(L("stamp_label").uppercased(with: appLocale))
                    .font(.system(size: 9, weight: .bold)).tracking(0.7).foregroundStyle(accent)
                Text(model.selectedIdentity?.name ?? L("your_name"))
                    .font(.system(size: 14, weight: .bold)).foregroundStyle(Color(rgb: 0x0F172A))
                Text(Date.now.formatted(.dateTime.day().month(.abbreviated).year().hour().minute().locale(appLocale)))
                    .font(.system(size: 10)).foregroundStyle(Color(rgb: 0x64748B))
            }
            .lineLimit(1)
            .minimumScaleFactor(0.2)
            Spacer(minLength: 0)
        }
        .padding(pad)
        .frame(width: width, height: height)
        .background(.white, in: RoundedRectangle(cornerRadius: min(height * 0.14, 10)))
        .overlay(RoundedRectangle(cornerRadius: min(height * 0.14, 10)).strokeBorder(Color(rgb: 0xD5DDE8), lineWidth: 0.75))
    }
}

struct PageSwitcher: View {
    @EnvironmentObject var model: AppModel
    let doc: OpenedDocument

    var body: some View {
        let count = doc.pdf.pageCount
        if count > 1 {
            HStack(spacing: 20) {
                Button { model.pageIndex -= 1; model.resetBox() } label: { Image(systemName: "chevron.left") }
                    .disabled(model.pageIndex == 0)
                    .accessibilityLabel(L("previous_page"))
                Text(L("page_fmt", model.pageIndex + 1, count))
                    .font(.subheadline.monospacedDigit())
                Button { model.pageIndex += 1; model.resetBox() } label: { Image(systemName: "chevron.right") }
                    .disabled(model.pageIndex >= count - 1)
                    .accessibilityLabel(L("next_page"))
            }
            .buttonStyle(.bordered)
            .buttonBorderShape(.circle)
        }
    }
}

struct CertificateCard: View {
    @EnvironmentObject var model: AppModel

    var body: some View {
        HStack(spacing: 14) {
            Image(systemName: "person.text.rectangle.fill")
                .font(.title3).foregroundStyle(Brand.blue)
                .frame(width: 42, height: 42)
                .background(Brand.blue.opacity(0.12), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            VStack(alignment: .leading, spacing: 2) {
                if let id = model.selectedIdentity {
                    Text(id.name).font(.headline).lineLimit(1)
                    Text(L("cert_details_fmt", id.issuer, id.validUntil.formatted(.dateTime.day().month().year().locale(appLocale))))
                        .font(.caption).foregroundStyle(id.isExpired ? Brand.red : .secondary).lineLimit(2)
                } else {
                    Text(L("no_certificate")).font(.headline)
                    Text(L("cert_hint_ios")).font(.caption).foregroundStyle(.secondary)
                }
            }
            Spacer()
            Button(model.selectedIdentity == nil ? L("select") : L("change")) { model.showCertificates = true }
                .buttonStyle(.bordered)
        }
        .card()
    }
}

struct AccentPicker: View {
    @EnvironmentObject var model: AppModel

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(L("accent_color")).font(.subheadline.weight(.semibold))
            HStack(spacing: 0) {
                ForEach(Brand.accents, id: \.self) { c in
                    Button { model.accent = c } label: {
                        Circle().fill(Color(rgb: c))
                            .frame(width: 30, height: 30)
                            .overlay(Circle().stroke(Color.primary, lineWidth: model.accent == c ? 2.5 : 0).padding(-4))
                            .frame(maxWidth: .infinity, minHeight: 44)
                    }
                    .accessibilityLabel(String(format: "#%06X", c))
                    .accessibilityAddTraits(model.accent == c ? .isSelected : [])
                }
            }
        }
        .card()
    }
}

struct OptionRow: View {
    let icon: String, title: String, text: String
    @Binding var isOn: Bool

    var body: some View {
        Toggle(isOn: $isOn) {
            HStack(spacing: 14) {
                Image(systemName: icon).font(.body.weight(.semibold)).foregroundStyle(Brand.indigo).frame(width: 28)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.subheadline.weight(.semibold))
                    Text(text).font(.caption).foregroundStyle(.secondary)
                }
            }
        }
        .padding(.vertical, 8)
    }
}

extension View {
    func card() -> some View {
        padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
    }
}

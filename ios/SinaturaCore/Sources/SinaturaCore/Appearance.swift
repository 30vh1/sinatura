import Foundation

/// Text drawn inside the signature box.
struct AppearanceText {
    var signerName: String
    var signingTime: Date
    var reason: String?
    var location: String?
    var label: String
    var locale: Locale
    var timeZone: TimeZone
    var accentColor: UInt32
}

/// One of the PDF base-14 fonts with WinAnsi encoding (no embedding needed, every viewer has them).
struct StandardFont {
    let resourceName: String
    let baseFont: String
    let widths: [Int]

    static let regular = StandardFont(resourceName: "F1", baseFont: "Helvetica", widths: StandardFontMetrics.helvetica)
    static let bold = StandardFont(resourceName: "F2", baseFont: "Helvetica-Bold", widths: StandardFontMetrics.helveticaBold)

    var dictionary: PDFObject {
        .dict(PDFDict([("Type", .name("Font")), ("Subtype", .name("Type1")), ("BaseFont", .name(baseFont)),
                       ("Encoding", .name("WinAnsiEncoding"))]))
    }

    /// Width in text space units (1/1000 em).
    func width(_ encoded: [UInt8]) -> Double {
        encoded.reduce(0) { $0 + Double($1 >= 32 ? widths[Int($1) - 32] : 0) }
    }

    /// Encodes to WinAnsi, replacing characters the font cannot draw with "?".
    static func winAnsi(_ s: String) -> [UInt8] {
        s.unicodeScalars.map { u -> UInt8 in
            let v = u.value
            if (0x20...0x7e).contains(v) || (0xa0...0xff).contains(v) { return UInt8(v) }
            if let b = cp1252Extras[v] { return b }
            if v == 0x2002 || v == 0x2003 || v == 0x2009 || v == 0x202f { return 0x20 } // spaces
            return UInt8(ascii: "?")
        }
    }

    private static let cp1252Extras: [UInt32: UInt8] = [
        0x20AC: 0x80, 0x201A: 0x82, 0x0192: 0x83, 0x201E: 0x84, 0x2026: 0x85, 0x2020: 0x86, 0x2021: 0x87,
        0x02C6: 0x88, 0x2030: 0x89, 0x0160: 0x8A, 0x2039: 0x8B, 0x0152: 0x8C, 0x017D: 0x8E, 0x2018: 0x91,
        0x2019: 0x92, 0x201C: 0x93, 0x201D: 0x94, 0x2022: 0x95, 0x2013: 0x96, 0x2014: 0x97, 0x02DC: 0x98,
        0x2122: 0x99, 0x0161: 0x9A, 0x203A: 0x9B, 0x0153: 0x9C, 0x017E: 0x9E, 0x0178: 0x9F,
    ]
}

/// Draws the card-style stamp, matching the Android app: white rounded card with a hairline border,
/// a check badge in the accent colour (dropped when the box is too narrow), and three tiers of text.
enum SignatureAppearance {
    static let border = rgb(0xD5DDE8), nameColor = rgb(0x0F172A), muted = rgb(0x64748B)

    static func contentStream(_ text: AppearanceText, width w: Double, height h: Double) -> Data {
        var cs = ContentStream()
        let accent = rgb(text.accentColor)
        let inset = 0.5
        let radius = min(h * 0.14, w * 0.14, 10)

        cs.fill(1, 1, 1)
        cs.roundedRect(inset, inset, w - 2 * inset, h - 2 * inset, radius); cs.op("f")
        cs.stroke(border); cs.op("\(f(0.75)) w")
        cs.roundedRect(inset, inset, w - 2 * inset, h - 2 * inset, radius); cs.op("S")

        let pad = max(min(h * 0.16, 12), 2)
        let badge = min(h - 2 * pad, h * 0.42, 26)
        let showBadge = w >= h * 1.8 && badge >= 6
        var textX = pad
        if showBadge {
            let cx = pad + badge / 2, cy = h / 2
            cs.fill(accent)
            cs.circle(cx, cy, badge / 2); cs.op("f")
            cs.stroke((1, 1, 1)); cs.op("\(f(badge * 0.1)) w 1 J 1 j")
            cs.op("\(f(cx - badge * 0.22)) \(f(cy + badge * 0.01)) m")
            cs.op("\(f(cx - badge * 0.06)) \(f(cy - badge * 0.15)) l")
            cs.op("\(f(cx + badge * 0.23)) \(f(cy + badge * 0.15)) l S")
            textX = pad + badge + pad * 0.8
        }

        let df = DateFormatter()
        df.locale = text.locale; df.timeZone = text.timeZone
        df.dateFormat = "d MMM yyyy, HH:mm:ss z"
        let label = StandardFont.winAnsi(text.label.uppercased(with: text.locale))
        let name = StandardFont.winAnsi(text.signerName)
        let date = StandardFont.winAnsi(df.string(from: text.signingTime))
        let extraText = [text.reason, text.location].compactMap { $0?.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }.joined(separator: "  \u{00B7}  ")
        let extra = extraText.isEmpty ? nil : StandardFont.winAnsi(extraText)

        let labelK = 0.62, nameK = 1.0, metaK = 0.72, tracking = 0.08
        let heightUnits = labelK * 1.25 + nameK * 1.3 + metaK * 1.3 * (extra != nil ? 2 : 1)
        let availW = w - textX - pad, availH = h - 2 * pad
        func units(_ font: StandardFont, _ s: [UInt8], _ k: Double, _ t: Double = 0) -> Double {
            (font.width(s) / 1000 + t * Double(s.count)) * k
        }
        let widest = max(units(.bold, label, labelK, tracking), units(.bold, name, nameK),
                         units(.regular, date, metaK), extra.map { units(.regular, $0, metaK) } ?? 0, 0.001)
        let size = max(min(availW / widest, availH / heightUnits, 15), 1)
        var baseline = h / 2 + size * heightUnits / 2

        func line(_ font: StandardFont, _ s: [UInt8], _ k: Double, _ lineK: Double, _ color: (Double, Double, Double), _ t: Double = 0) {
            let fs = size * k
            baseline -= fs * lineK
            cs.op("BT")
            cs.op("/\(font.resourceName) \(f(fs)) Tf")
            cs.fill(color)
            cs.op("\(f(t * fs)) Tc")
            cs.op("\(f(textX)) \(f(baseline + fs * (lineK - 1) * 0.5 + fs * 0.22)) Td")
            cs.text(s); cs.op("Tj")
            cs.op("ET")
        }
        line(.bold, label, labelK, 1.25, accent, tracking)
        line(.bold, name, nameK, 1.3, nameColor)
        line(.regular, date, metaK, 1.3, muted)
        if let e = extra { line(.regular, e, metaK, 1.3, muted) }
        return cs.data
    }

    static func rgb(_ c: UInt32) -> (Double, Double, Double) {
        (Double((c >> 16) & 0xff) / 255, Double((c >> 8) & 0xff) / 255, Double(c & 0xff) / 255)
    }

    static func f(_ v: Double) -> String { PDFWriter.formatReal(v) }
}

/// Small helper to write PDF content stream operators.
struct ContentStream {
    var data = Data()
    private let k = 0.5523 // Bézier circle constant

    mutating func op(_ s: String) { data.append(contentsOf: Array(s.utf8)); data.append(0x0a) }

    mutating func fill(_ r: Double, _ g: Double, _ b: Double) { op("\(f(r)) \(f(g)) \(f(b)) rg") }
    mutating func fill(_ c: (Double, Double, Double)) { fill(c.0, c.1, c.2) }
    mutating func stroke(_ c: (Double, Double, Double)) { op("\(f(c.0)) \(f(c.1)) \(f(c.2)) RG") }

    mutating func text(_ bytes: [UInt8]) {
        var out = Data(); PDFWriter.writeString(Data(bytes), to: &out)
        data.append(out); data.append(0x20)
    }

    mutating func roundedRect(_ x: Double, _ y: Double, _ w: Double, _ h: Double, _ r: Double) {
        let c = r * k
        op("\(f(x + r)) \(f(y)) m")
        op("\(f(x + w - r)) \(f(y)) l")
        op("\(f(x + w - r + c)) \(f(y)) \(f(x + w)) \(f(y + r - c)) \(f(x + w)) \(f(y + r)) c")
        op("\(f(x + w)) \(f(y + h - r)) l")
        op("\(f(x + w)) \(f(y + h - r + c)) \(f(x + w - r + c)) \(f(y + h)) \(f(x + w - r)) \(f(y + h)) c")
        op("\(f(x + r)) \(f(y + h)) l")
        op("\(f(x + r - c)) \(f(y + h)) \(f(x)) \(f(y + h - r + c)) \(f(x)) \(f(y + h - r)) c")
        op("\(f(x)) \(f(y + r)) l")
        op("\(f(x)) \(f(y + r - c)) \(f(x + r - c)) \(f(y)) \(f(x + r)) \(f(y)) c")
        op("h")
    }

    mutating func circle(_ cx: Double, _ cy: Double, _ r: Double) {
        let c = r * k
        op("\(f(cx + r)) \(f(cy)) m")
        op("\(f(cx + r)) \(f(cy + c)) \(f(cx + c)) \(f(cy + r)) \(f(cx)) \(f(cy + r)) c")
        op("\(f(cx - c)) \(f(cy + r)) \(f(cx - r)) \(f(cy + c)) \(f(cx - r)) \(f(cy)) c")
        op("\(f(cx - r)) \(f(cy - c)) \(f(cx - c)) \(f(cy - r)) \(f(cx)) \(f(cy - r)) c")
        op("\(f(cx + c)) \(f(cy - r)) \(f(cx + r)) \(f(cy - c)) \(f(cx + r)) \(f(cy)) c")
        op("h")
    }

    private func f(_ v: Double) -> String { PDFWriter.formatReal(v) }
}

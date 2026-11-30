import Foundation

/// A rectangle in PDF user space: origin at the bottom-left of the page, units are points.
public struct PDFRect: Equatable {
    public var x: Double, y: Double, width: Double, height: Double
    public init(x: Double, y: Double, width: Double, height: Double) {
        self.x = x; self.y = y; self.width = width; self.height = height
    }
}

/// Where and how the visible signature is drawn, plus the metadata stored in the signature dictionary.
public struct SignatureRequest {
    /// Zero-based page index.
    public var pageIndex: Int
    /// Box on the page, in PDF user space of the unrotated page.
    public var rect: PDFRect
    public var reason: String?
    public var location: String?
    public var contactInfo: String?
    /// Heading drawn on the stamp, already translated (e.g. "FIRMADO DIGITALMENTE").
    public var stampLabel: String
    /// Language used to format the date on the stamp.
    public var locale: Locale
    public var timeZone: TimeZone
    /// Accent colour of the stamp as 0xRRGGBB.
    public var accentColor: UInt32

    public static let defaultAccent: UInt32 = 0x2563EB

    public init(pageIndex: Int, rect: PDFRect, reason: String? = nil, location: String? = nil, contactInfo: String? = nil,
                stampLabel: String = "DIGITALLY SIGNED", locale: Locale = Locale(identifier: "en_US"),
                timeZone: TimeZone = .current, accentColor: UInt32 = SignatureRequest.defaultAccent) {
        self.pageIndex = pageIndex; self.rect = rect; self.reason = reason; self.location = location
        self.contactInfo = contactInfo; self.stampLabel = stampLabel; self.locale = locale
        self.timeZone = timeZone; self.accentColor = accentColor
    }
}

/// Size, origin and rotation of a page, used to turn a box placed on screen (as the user sees the
/// page) into a rectangle in the page's own PDF coordinates.
public struct PageGeometry: Equatable {
    public var cropX: Double, cropY: Double, cropWidth: Double, cropHeight: Double
    /// Clockwise display rotation: 0, 90, 180 or 270.
    public var rotation: Int

    public init(cropX: Double, cropY: Double, cropWidth: Double, cropHeight: Double, rotation: Int) {
        self.cropX = cropX; self.cropY = cropY; self.cropWidth = cropWidth; self.cropHeight = cropHeight; self.rotation = rotation
    }

    private var sideways: Bool { rotation == 90 || rotation == 270 }
    public var displayWidth: Double { sideways ? cropHeight : cropWidth }
    public var displayHeight: Double { sideways ? cropWidth : cropHeight }

    /// Converts a box given as fractions of the displayed page (origin top-left) to unrotated PDF user space.
    public func toPDFRect(left: Double, top: Double, width: Double, height: Double) -> PDFRect {
        let dx = left * displayWidth, dy = top * displayHeight
        let dw = width * displayWidth, dh = height * displayHeight
        let w = cropWidth, h = cropHeight
        switch rotation {
        case 90: return PDFRect(x: cropX + dy, y: cropY + dx, width: dh, height: dw)
        case 180: return PDFRect(x: cropX + w - dx - dw, y: cropY + dy, width: dw, height: dh)
        case 270: return PDFRect(x: cropX + w - dy - dh, y: cropY + h - dx - dw, width: dh, height: dw)
        default: return PDFRect(x: cropX + dx, y: cropY + h - dy - dh, width: dw, height: dh)
        }
    }
}

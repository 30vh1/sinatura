import Foundation

public enum PDFError: Error, LocalizedError, Equatable {
    case notAPDF
    case encrypted
    case malformed(String)
    case pageOutOfRange(Int, Int)
    case certifiedNoChanges

    public var errorDescription: String? {
        switch self {
        case .notAPDF: return "The file is not a PDF."
        case .encrypted: return "Password-protected PDFs are not supported."
        case .malformed(let why): return "The PDF could not be read (\(why))."
        case .pageOutOfRange(let p, let n): return "Page \(p + 1) does not exist (document has \(n) pages)."
        case .certifiedNoChanges: return "This document is certified and does not allow further signatures."
        }
    }
}

/// Tokenizer and object parser over the raw bytes of a PDF.
struct PDFLexer {
    let bytes: [UInt8]
    var pos: Int

    init(_ bytes: [UInt8], at pos: Int = 0) { self.bytes = bytes; self.pos = pos }

    static func isWhite(_ b: UInt8) -> Bool { b == 0x20 || b == 0x0a || b == 0x0d || b == 0x09 || b == 0x0c || b == 0x00 }
    static func isDelim(_ b: UInt8) -> Bool { "()<>[]{}/%".utf8.contains(b) }

    var atEnd: Bool { pos >= bytes.count }

    mutating func skipWhitespace() {
        while pos < bytes.count {
            let b = bytes[pos]
            if PDFLexer.isWhite(b) { pos += 1 }
            else if b == UInt8(ascii: "%") {
                while pos < bytes.count && bytes[pos] != 0x0a && bytes[pos] != 0x0d { pos += 1 }
            } else { break }
        }
    }

    /// Reads a bare keyword or number token (no delimiters).
    mutating func word() -> String {
        skipWhitespace()
        let start = pos
        while pos < bytes.count && !PDFLexer.isWhite(bytes[pos]) && !PDFLexer.isDelim(bytes[pos]) { pos += 1 }
        return String(decoding: bytes[start..<pos], as: UTF8.self)
    }

    func peekWord(_ w: String) -> Bool {
        var l = self; l.skipWhitespace()
        let u = Array(w.utf8)
        guard l.pos + u.count <= bytes.count, Array(bytes[l.pos..<(l.pos + u.count)]) == u else { return false }
        let after = l.pos + u.count
        return after == bytes.count || PDFLexer.isWhite(bytes[after]) || PDFLexer.isDelim(bytes[after])
    }

    mutating func expect(_ w: String) throws {
        let got = word()
        guard got == w else { throw PDFError.malformed("expected \(w), found \(got.prefix(20)) at \(pos)") }
    }

    /// Parses one object. "n g R" references are recognized.
    mutating func object() throws -> PDFObject {
        skipWhitespace()
        guard pos < bytes.count else { throw PDFError.malformed("unexpected end of file") }
        let b = bytes[pos]
        switch b {
        case UInt8(ascii: "/"):
            pos += 1
            var name = [UInt8]()
            while pos < bytes.count && !PDFLexer.isWhite(bytes[pos]) && !PDFLexer.isDelim(bytes[pos]) {
                if bytes[pos] == UInt8(ascii: "#"), pos + 2 < bytes.count,
                   let v = UInt8(String(decoding: bytes[(pos + 1)...(pos + 2)], as: UTF8.self), radix: 16) {
                    name.append(v); pos += 3
                } else { name.append(bytes[pos]); pos += 1 }
            }
            return .name(String(decoding: name, as: UTF8.self))
        case UInt8(ascii: "("):
            return .string(literalString())
        case UInt8(ascii: "<"):
            if pos + 1 < bytes.count && bytes[pos + 1] == UInt8(ascii: "<") {
                pos += 2
                var d = PDFDict()
                while true {
                    skipWhitespace()
                    guard pos < bytes.count else { throw PDFError.malformed("unterminated dictionary") }
                    if bytes[pos] == UInt8(ascii: ">") { pos += 2; break }
                    guard case .name(let key) = try object() else { throw PDFError.malformed("dictionary key at \(pos)") }
                    let value = try object()
                    if case .null = value { continue }
                    d[key] = value
                }
                return .dict(d)
            }
            pos += 1
            var hex = [UInt8]()
            while pos < bytes.count && bytes[pos] != UInt8(ascii: ">") {
                if !PDFLexer.isWhite(bytes[pos]) { hex.append(bytes[pos]) }
                pos += 1
            }
            pos += 1
            return .string(Data(hex: String(decoding: hex, as: UTF8.self)) ?? Data())
        case UInt8(ascii: "["):
            pos += 1
            var a = [PDFObject]()
            while true {
                skipWhitespace()
                guard pos < bytes.count else { throw PDFError.malformed("unterminated array") }
                if bytes[pos] == UInt8(ascii: "]") { pos += 1; break }
                a.append(try object())
            }
            return .array(a)
        default:
            let w = word()
            if w.isEmpty { pos += 1; throw PDFError.malformed("unexpected byte \(b) at \(pos - 1)") }
            switch w {
            case "true": return .bool(true)
            case "false": return .bool(false)
            case "null": return .null
            default: break
            }
            if let i = Int(w) {
                // Possible reference "n g R".
                var l = self
                let g = l.word()
                if let gen = Int(g), l.peekWord("R") {
                    _ = l.word(); self = l
                    return .ref(PDFRef(i, gen))
                }
                return .int(i)
            }
            if let r = Double(w) { return .real(r) }
            if w.hasPrefix("."), let r = Double("0" + w) { return .real(r) }
            if w.hasPrefix("-."), let r = Double("-0" + w.dropFirst()) { return .real(r) }
            throw PDFError.malformed("unknown token \(w.prefix(20))")
        }
    }

    private mutating func literalString() -> Data {
        pos += 1
        var out = [UInt8](); var depth = 1
        while pos < bytes.count {
            let c = bytes[pos]; pos += 1
            switch c {
            case UInt8(ascii: "("): depth += 1; out.append(c)
            case UInt8(ascii: ")"):
                depth -= 1
                if depth == 0 { return Data(out) }
                out.append(c)
            case UInt8(ascii: "\\"):
                guard pos < bytes.count else { break }
                let e = bytes[pos]; pos += 1
                switch e {
                case UInt8(ascii: "n"): out.append(0x0a)
                case UInt8(ascii: "r"): out.append(0x0d)
                case UInt8(ascii: "t"): out.append(0x09)
                case UInt8(ascii: "b"): out.append(0x08)
                case UInt8(ascii: "f"): out.append(0x0c)
                case 0x0d: if pos < bytes.count && bytes[pos] == 0x0a { pos += 1 }
                case 0x0a: break
                case UInt8(ascii: "0")...UInt8(ascii: "7"):
                    var v = Int(e - 48); var n = 1
                    while n < 3, pos < bytes.count, bytes[pos] >= 48, bytes[pos] <= 55 {
                        v = v * 8 + Int(bytes[pos] - 48); pos += 1; n += 1
                    }
                    out.append(UInt8(v & 0xff))
                default: out.append(e)
                }
            default: out.append(c)
            }
        }
        return Data(out)
    }
}

/// Inflate (zlib) and PNG predictor decoding, the only filters needed to read xref and object streams.
enum StreamDecoder {
    static func decode(_ dict: PDFDict, _ data: Data) throws -> Data {
        var filters = [String](); var parms = [PDFObject?]()
        switch dict["Filter"] {
        case .name(let n)?: filters = [n]; parms = [dict["DecodeParms"]]
        case .array(let a)?:
            filters = a.compactMap { $0.name }
            let p = dict["DecodeParms"]?.array ?? []
            parms = filters.indices.map { $0 < p.count ? p[$0] : nil }
        default: return data
        }
        var out = data
        for (i, f) in filters.enumerated() {
            guard f == "FlateDecode" || f == "Fl" else { throw PDFError.malformed("unsupported filter \(f)") }
            out = try Inflate.inflate(out)
            if let p = parms[i]?.dict { out = try unpredict(out, p) }
        }
        return out
    }

    static func unpredict(_ data: Data, _ p: PDFDict) throws -> Data {
        let predictor = p["Predictor"]?.int ?? 1
        guard predictor >= 10 else {
            if predictor == 1 { return data }
            throw PDFError.malformed("unsupported predictor \(predictor)")
        }
        let colors = p["Colors"]?.int ?? 1, bpc = p["BitsPerComponent"]?.int ?? 8, columns = p["Columns"]?.int ?? 1
        let bpp = max(1, (colors * bpc + 7) / 8)
        let rowLen = (colors * bpc * columns + 7) / 8
        let src = [UInt8](data)
        var out = [UInt8](); out.reserveCapacity(src.count)
        var prev = [UInt8](repeating: 0, count: rowLen)
        var i = 0
        while i + 1 + rowLen <= src.count {
            let type = src[i]; var row = Array(src[(i + 1)..<(i + 1 + rowLen)]); i += 1 + rowLen
            for x in 0..<rowLen {
                let left = x >= bpp ? Int(row[x - bpp]) : 0
                let up = Int(prev[x])
                let upLeft = x >= bpp ? Int(prev[x - bpp]) : 0
                var add: Int
                switch type {
                case 0: add = 0
                case 1: add = left
                case 2: add = up
                case 3: add = (left + up) / 2
                case 4:
                    let pp = left + up - upLeft
                    let pa = abs(pp - left), pb = abs(pp - up), pc = abs(pp - upLeft)
                    add = pa <= pb && pa <= pc ? left : (pb <= pc ? up : upLeft)
                default: throw PDFError.malformed("bad PNG row type \(type)")
                }
                row[x] = UInt8((Int(row[x]) + add) & 0xff)
            }
            out += row; prev = row
        }
        return Data(out)
    }
}

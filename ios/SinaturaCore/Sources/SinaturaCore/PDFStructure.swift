import Foundation

/// Signatures are appended as incremental updates, which only work on a structurally sound file.
/// A damaged file is opened by rebuilding its cross-reference table, but Acrobat repairs it its
/// own way, and the offsets of our update (xref, ByteRange) then no longer match: Acrobat reports
/// every signature as "errors in the formatting or information contained in this signature".
/// Seen in the wild with web exports (dompdf) served with bytes before "%PDF-" and the end of the
/// file cut off, so there is no startxref/%%EOF.
///
/// Same checks as the Android core (PdfStructure.kt). Android rewrites such a file with PdfBox;
/// here the bytes before the header are dropped and the first update carries a complete
/// cross-reference table with no /Prev, so readers never need the damaged one.
enum PDFStructure {

    /// The file to sign, and whether its cross-reference table must be rebuilt and written in full.
    static func prepareForSigning(_ pdf: Data) -> (pdf: Data, rebuild: Bool) {
        let bytes = [UInt8](pdf)
        if isSound(bytes) || hasSignatures(bytes) { return (pdf, false) }
        if let k = find(Array("%PDF-".utf8), in: bytes, from: 0, to: min(bytes.count, 1024 + 5)), k > 0 {
            return (Data(bytes[k...]), true)
        }
        return (pdf, true)
    }

    /// True when the header is at byte 0 and the trailing `startxref … %%EOF` points at a
    /// cross-reference section whose entries point at the objects they name, following /Prev.
    static func isSound(_ bytes: [UInt8]) -> Bool {
        guard bytes.starts(with: Array("%PDF-".utf8)) else { return false }
        let tail = latin1(Array(bytes.suffix(1024)))
        guard let m = tail.range(of: #"startxref\s+(\d+)\s+%%EOF\s*$"#, options: .regularExpression),
              let first = Int(tail[m].split(whereSeparator: { $0.isWhitespace })[1]) else { return false }
        var offset: Int? = first
        var seen = Set<Int>()
        while let o = offset {
            guard o > 0, o < bytes.count, seen.insert(o).inserted else { return false }
            if starts(bytes, "xref", at: o) {
                guard let prev = checkXrefTable(bytes, at: o) else { return false }
                offset = prev
            } else if objectNumber(bytes, at: o) != nil {
                let end = find(Array("stream".utf8), in: bytes, from: o, to: bytes.count) ?? bytes.count
                offset = prevIn(latin1(Array(bytes[o..<end])))
            } else {
                return false
            }
        }
        return true
    }

    static func hasSignatures(_ bytes: [UInt8]) -> Bool {
        find(Array("/ByteRange".utf8), in: bytes, from: 0, to: bytes.count) != nil
    }

    /// Checks a classic table; returns `.some(prev)` (prev is nil without /Prev), or `.none` when an entry is wrong.
    private static func checkXrefTable(_ bytes: [UInt8], at offset: Int) -> Int?? {
        guard let trailerAt = find(Array("trailer".utf8), in: bytes, from: offset, to: bytes.count) else { return .none }
        let tokens = latin1(Array(bytes[(offset + 4)..<trailerAt])).split(whereSeparator: { $0.isWhitespace }).map(String.init)
        var i = 0
        while i < tokens.count {
            guard let start = Int(tokens[i]), i + 1 < tokens.count, let count = Int(tokens[i + 1]) else { return .none }
            i += 2
            for n in 0..<count {
                guard i + 2 < tokens.count, let off = Int(tokens[i]) else { return .none }
                let type = tokens[i + 2]
                i += 3
                if type == "n" && objectNumber(bytes, at: off) != start + n { return .none }
            }
        }
        let end = find(Array("startxref".utf8), in: bytes, from: trailerAt, to: bytes.count) ?? bytes.count
        return .some(prevIn(latin1(Array(bytes[trailerAt..<end]))))
    }

    private static func prevIn(_ dict: String) -> Int? {
        guard let r = dict.range(of: #"/Prev\s+\d+"#, options: .regularExpression) else { return nil }
        return Int(dict[r].dropFirst(5).trimmingCharacters(in: .whitespacesAndNewlines))
    }

    /// The object number declared at `offset` ("n g obj"), if any.
    private static func objectNumber(_ bytes: [UInt8], at offset: Int) -> Int? {
        guard offset >= 0, offset < bytes.count else { return nil }
        let s = latin1(Array(bytes[offset..<min(bytes.count, offset + 32)]))
        guard let r = s.range(of: #"^\d+\s+\d+\s+obj"#, options: .regularExpression) else { return nil }
        return Int(s[r].prefix(while: { $0.isNumber }))
    }

    private static func starts(_ bytes: [UInt8], _ s: String, at offset: Int) -> Bool {
        let p = Array(s.utf8)
        return offset + p.count <= bytes.count && Array(bytes[offset..<(offset + p.count)]) == p
    }

    private static func latin1(_ bytes: [UInt8]) -> String { String(bytes.map { Character(Unicode.Scalar($0)) }) }

    private static func find(_ p: [UInt8], in bytes: [UInt8], from: Int, to: Int) -> Int? {
        guard !p.isEmpty, from <= to - p.count else { return nil }
        var i = from
        while i <= to - p.count {
            if bytes[i] == p[0] && Array(bytes[i..<(i + p.count)]) == p { return i }
            i += 1
        }
        return nil
    }
}

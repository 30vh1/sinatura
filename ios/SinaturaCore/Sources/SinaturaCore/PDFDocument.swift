import Foundation

/// Read-only view of an existing PDF: cross-reference tables, objects and the page tree.
public final class PDFFile {
    enum XrefEntry {
        case offset(Int, generation: Int)
        case compressed(stream: Int, index: Int)
        case free
    }

    public let data: Data
    let bytes: [UInt8]
    private(set) var xref: [Int: XrefEntry] = [:]
    /// Trailer of the newest revision.
    public private(set) var trailer = PDFDict()
    /// Offset of the newest cross-reference section ("startxref").
    private(set) var startXref = 0
    /// Whether the newest revision uses a cross-reference stream (PDF 1.5+).
    private(set) var usesXrefStream = false
    private var cache: [Int: PDFObject] = [:]
    private var objectStreams: [Int: [Int: PDFObject]] = [:]

    /// - Parameter rebuildXref: ignore the file's cross-reference table and rebuild it by scanning,
    ///   for files that are damaged (see `PDFStructure`).
    public init(_ data: Data, rebuildXref: Bool = false) throws {
        self.data = data
        self.bytes = [UInt8](data)
        guard bytes.count > 8, findForward("%PDF-", from: 0, limit: 1024) != nil else { throw PDFError.notAPDF }
        do {
            if rebuildXref { try reconstructXref() } else { try loadXref() }
        } catch {
            try reconstructXref()
        }
        if trailer["Encrypt"] != nil { throw PDFError.encrypted }
        guard catalog != nil else { throw PDFError.malformed("no document catalog") }
    }

    /// Highest object number in use + 1.
    var size: Int { max(trailer["Size"]?.int ?? 0, (xref.keys.max() ?? 0) + 1) }

    public var rootRef: PDFRef? { trailer["Root"]?.ref }
    public var catalog: PDFDict? { resolve(trailer["Root"]).dict }

    // MARK: Objects

    /// Follows references until a direct object is reached.
    public func resolve(_ obj: PDFObject?) -> PDFObject {
        var o = obj ?? .null; var hops = 0
        while case .ref(let r) = o, hops < 32 { o = object(r); hops += 1 }
        return o
    }

    public func object(_ ref: PDFRef) -> PDFObject {
        if let c = cache[ref.number] { return c }
        let o = (try? loadObject(ref.number)) ?? .null
        cache[ref.number] = o
        return o
    }

    private func loadObject(_ num: Int) throws -> PDFObject {
        switch xref[num] {
        case .offset(let off, _)?: return try parseIndirect(at: off).1
        case .compressed(let s, _)?:
            if objectStreams[s] == nil { objectStreams[s] = try readObjectStream(s) }
            return objectStreams[s]?[num] ?? .null
        case .free?, nil: return .null
        }
    }

    /// Parses "n g obj ... endobj" at an offset.
    func parseIndirect(at offset: Int) throws -> (PDFRef, PDFObject) {
        var l = PDFLexer(bytes, at: offset)
        guard let n = Int(l.word()), let g = Int(l.word()) else { throw PDFError.malformed("bad object header at \(offset)") }
        try l.expect("obj")
        let o = try l.object()
        if l.peekWord("stream"), case .dict(let d) = o {
            _ = l.word()
            // Stream data starts after the EOL that follows "stream".
            if l.pos < bytes.count && bytes[l.pos] == 0x0d { l.pos += 1 }
            if l.pos < bytes.count && bytes[l.pos] == 0x0a { l.pos += 1 }
            let start = l.pos
            var length = -1
            switch d["Length"] {
            case .int(let i)?: length = i
            case .ref(let r)? where r.number != n: length = resolve(.ref(r)).int ?? -1
            default: break
            }
            if length < 0 || start + length > bytes.count || !endstreamFollows(start + length) {
                guard let e = findForward("endstream", from: start, limit: bytes.count) else {
                    throw PDFError.malformed("unterminated stream")
                }
                var end = e
                if end > start && bytes[end - 1] == 0x0a { end -= 1 }
                if end > start && bytes[end - 1] == 0x0d { end -= 1 }
                length = end - start
            }
            return (PDFRef(n, g), .stream(d, Data(bytes[start..<(start + length)])))
        }
        return (PDFRef(n, g), o)
    }

    private func endstreamFollows(_ at: Int) -> Bool {
        PDFLexer(bytes, at: at).peekWord("endstream")
    }

    private func readObjectStream(_ num: Int) throws -> [Int: PDFObject] {
        guard case .stream(let d, let raw) = object(PDFRef(num)) else { return [:] }
        let data = [UInt8](try StreamDecoder.decode(d, raw))
        let n = d["N"]?.int ?? 0, first = d["First"]?.int ?? 0
        var header = PDFLexer(data)
        var pairs = [(Int, Int)]()
        for _ in 0..<n {
            guard let num = Int(header.word()), let off = Int(header.word()) else { break }
            pairs.append((num, off))
        }
        var out = [Int: PDFObject]()
        for (num, off) in pairs {
            var l = PDFLexer(data, at: first + off)
            if let o = try? l.object() { out[num] = o }
        }
        return out
    }

    // MARK: Cross-reference

    private func loadXref() throws {
        guard let sx = findBackward("startxref", limit: 2048) else { throw PDFError.malformed("no startxref") }
        var l = PDFLexer(bytes, at: sx + 9)
        guard let off = Int(l.word()), off > 0, off < bytes.count else { throw PDFError.malformed("bad startxref") }
        startXref = off
        var next: Int? = off
        var seen = Set<Int>()
        var first = true
        while let o = next, !seen.contains(o) {
            seen.insert(o)
            let (t, isStream) = try readXrefSection(at: o)
            if first { trailer = t; usesXrefStream = isStream; first = false }
            if let hybrid = t["XRefStm"]?.int { _ = try? readXrefSection(at: hybrid) }
            next = t["Prev"]?.int
        }
        guard trailer["Root"] != nil else { throw PDFError.malformed("trailer has no Root") }
    }

    private func readXrefSection(at offset: Int) throws -> (PDFDict, Bool) {
        var l = PDFLexer(bytes, at: offset)
        if l.peekWord("xref") {
            _ = l.word()
            while !l.peekWord("trailer") {
                guard let start = Int(l.word()), let count = Int(l.word()) else { throw PDFError.malformed("bad xref subsection") }
                for i in 0..<count {
                    let a = l.word(), b = l.word(), t = l.word()
                    guard let off = Int(a), let gen = Int(b) else { throw PDFError.malformed("bad xref entry") }
                    let num = start + i
                    if t == "n", xref[num] == nil, off > 0 { xref[num] = .offset(off, generation: gen) }
                    else if xref[num] == nil { xref[num] = .free }
                }
            }
            _ = l.word()
            guard case .dict(let t) = try l.object() else { throw PDFError.malformed("bad trailer") }
            return (t, false)
        }
        // Cross-reference stream.
        let (_, obj) = try parseIndirect(at: offset)
        guard case .stream(let d, let raw) = obj, d["Type"]?.name == "XRef" else { throw PDFError.malformed("bad xref stream") }
        let data = [UInt8](try StreamDecoder.decode(d, raw))
        let w = (d["W"]?.array ?? []).compactMap { $0.int }
        guard w.count == 3 else { throw PDFError.malformed("bad /W") }
        var index = (d["Index"]?.array ?? []).compactMap { $0.int }
        if index.isEmpty { index = [0, d["Size"]?.int ?? 0] }
        var p = 0
        func field(_ width: Int, default def: Int) -> Int {
            if width == 0 { return def }
            var v = 0
            for _ in 0..<width { v = (v << 8) | Int(p < data.count ? data[p] : 0); p += 1 }
            return v
        }
        for s in stride(from: 0, to: index.count - 1, by: 2) {
            for i in 0..<index[s + 1] {
                let type = field(w[0], default: 1), f2 = field(w[1], default: 0), f3 = field(w[2], default: 0)
                let num = index[s] + i
                guard xref[num] == nil else { continue }
                if type == 1 { xref[num] = .offset(f2, generation: f3) }
                else if type == 2 { xref[num] = .compressed(stream: f2, index: f3) }
                else { xref[num] = .free }
            }
        }
        return (d, true)
    }

    /// Rebuilds the cross-reference by scanning for "n g obj", for files whose xref is damaged.
    private func reconstructXref() throws {
        xref = [:]; cache = [:]
        var i = 0
        let objKw = Array(" obj".utf8)
        while let hit = findForward(" obj", from: i, limit: bytes.count) {
            i = hit + objKw.count
            // Walk back over "n g".
            var j = hit - 1
            while j >= 0 && bytes[j] >= 48 && bytes[j] <= 57 { j -= 1 }
            guard j < hit - 1, j >= 0, bytes[j] == 0x20 else { continue }
            let genStart = j + 1
            var k = j - 1
            while k >= 0 && bytes[k] >= 48 && bytes[k] <= 57 { k -= 1 }
            guard k < j - 1 else { continue }
            if k >= 0 && !PDFLexer.isWhite(bytes[k]) && !PDFLexer.isDelim(bytes[k]) { continue }
            let num = Int(String(decoding: bytes[(k + 1)..<j], as: UTF8.self)) ?? -1
            let gen = Int(String(decoding: bytes[genStart..<hit], as: UTF8.self)) ?? 0
            if num > 0 { xref[num] = .offset(k + 1, generation: gen) }
        }
        // Objects inside object streams.
        for (num, _) in xref {
            if case .stream(let d, _) = object(PDFRef(num)), d["Type"]?.name == "ObjStm",
               let objs = try? readObjectStream(num) {
                for n in objs.keys where xref[n] == nil { xref[n] = .compressed(stream: num, index: 0) }
            }
        }
        cache = [:]
        var t = PDFDict()
        if let tr = findBackward("trailer", limit: bytes.count) {
            var l = PDFLexer(bytes, at: tr + 7)
            if case .dict(let d)? = try? l.object() { t = d }
        }
        if t["Root"] == nil {
            for num in xref.keys.sorted() where object(PDFRef(num)).dict?["Type"]?.name == "Catalog" {
                t["Root"] = .ref(PDFRef(num)); break
            }
        }
        t["Prev"] = nil; t["XRefStm"] = nil
        trailer = t
        startXref = 0
        usesXrefStream = false
        guard trailer["Root"] != nil else { throw PDFError.malformed("no catalog found") }
    }

    // MARK: Pages

    public struct Page {
        public let ref: PDFRef
        public let dict: PDFDict
        public let mediaBox: [Double]
        public let cropBox: [Double]
        /// Clockwise rotation, normalized to 0, 90, 180 or 270.
        public let rotation: Int

        public var geometry: PageGeometry {
            let b = cropBox
            return PageGeometry(cropX: min(b[0], b[2]), cropY: min(b[1], b[3]),
                                cropWidth: abs(b[2] - b[0]), cropHeight: abs(b[3] - b[1]), rotation: rotation)
        }
    }

    public lazy var pages: [Page] = {
        var out = [Page]()
        var visited = Set<Int>()
        func walk(_ obj: PDFObject?, inherited: PDFDict) {
            guard let r = obj?.ref, !visited.contains(r.number) else { return }
            visited.insert(r.number)
            guard let d = resolve(.ref(r)).dict else { return }
            var inh = inherited
            for k in ["MediaBox", "CropBox", "Rotate", "Resources"] { if let v = d[k] { inh[k] = v } }
            if d["Type"]?.name == "Pages" || (d["Kids"] != nil && d["Type"]?.name != "Page") {
                for kid in resolve(d["Kids"]).array ?? [] { walk(kid, inherited: inh) }
            } else {
                let box = { (k: String) -> [Double]? in
                    let a = (self.resolve(inh[k]).array ?? []).compactMap { self.resolve($0).number }
                    return a.count == 4 ? a : nil
                }
                let media = box("MediaBox") ?? [0, 0, 612, 792]
                let crop = box("CropBox").map { c in
                    // Crop box is clipped to the media box.
                    [max(min(c[0], c[2]), min(media[0], media[2])), max(min(c[1], c[3]), min(media[1], media[3])),
                     min(max(c[0], c[2]), max(media[0], media[2])), min(max(c[1], c[3]), max(media[1], media[3]))]
                } ?? media
                let rot = (((resolve(inh["Rotate"]).int ?? 0) % 360) + 360) % 360
                out.append(Page(ref: r, dict: d, mediaBox: media, cropBox: crop, rotation: rot / 90 * 90))
            }
        }
        walk(catalog?["Pages"], inherited: PDFDict())
        return out
    }()

    // MARK: Byte search

    func findForward(_ s: String, from: Int, limit: Int) -> Int? {
        let p = Array(s.utf8); let end = min(bytes.count, limit) - p.count
        guard from <= end else { return nil }
        var i = from
        while i <= end {
            if bytes[i] == p[0] {
                var ok = true
                for k in 1..<p.count where bytes[i + k] != p[k] { ok = false; break }
                if ok { return i }
            }
            i += 1
        }
        return nil
    }

    func findBackward(_ s: String, limit: Int) -> Int? {
        let p = Array(s.utf8)
        var i = bytes.count - p.count
        let stop = max(0, bytes.count - limit)
        while i >= stop {
            if bytes[i] == p[0] {
                var ok = true
                for k in 1..<p.count where bytes[i + k] != p[k] { ok = false; break }
                if ok { return i }
            }
            i -= 1
        }
        return nil
    }
}

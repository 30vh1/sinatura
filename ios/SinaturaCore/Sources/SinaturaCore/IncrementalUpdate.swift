import Foundation

/// Appends new and changed objects to a PDF without touching the original bytes, so existing
/// signatures stay valid. Writes a classic xref table or an xref stream, matching the original.
final class IncrementalUpdate {
    let file: PDFFile
    private var nextNumber: Int
    private var order: [Int] = []
    private var bodies: [Int: (PDFRef, Data)] = [:]

    init(_ file: PDFFile) {
        self.file = file
        nextNumber = file.size
    }

    func allocate() -> PDFRef { defer { nextNumber += 1 }; return PDFRef(nextNumber) }

    func set(_ ref: PDFRef, _ obj: PDFObject) { setRaw(ref, PDFWriter.serialize(obj)) }

    func setRaw(_ ref: PDFRef, _ body: Data) {
        if bodies[ref.number] == nil { order.append(ref.number) }
        bodies[ref.number] = (ref, body)
    }

    @discardableResult
    func add(_ obj: PDFObject) -> PDFRef { let r = allocate(); set(r, obj); return r }

    /// The current version of an object: our pending change if any, otherwise the file's.
    func current(_ ref: PDFRef) -> PDFObject {
        if let (_, body) = bodies[ref.number] { var l = PDFLexer([UInt8](body)); if let o = try? l.object() { return o } }
        return file.object(ref)
    }

    /// Serializes the update. Returns the whole new file and the offset of each written object.
    func build() -> (Data, [Int: Int]) {
        var out = file.data
        if out.last != 0x0a && out.last != 0x0d { out.append(0x0a) }
        var offsets = [Int: Int]()
        for n in order {
            let (ref, body) = bodies[n]!
            offsets[n] = out.count
            out.append(contentsOf: Array("\(ref.number) \(ref.generation) obj\n".utf8))
            out.append(body)
            out.append(contentsOf: Array("\nendobj\n".utf8))
        }

        var trailer = PDFDict()
        trailer["Root"] = file.trailer["Root"]
        if let info = file.trailer["Info"] { trailer["Info"] = info }
        if let id = file.trailer["ID"] { trailer["ID"] = id }
        let prev = file.startXref

        let hasCompressed = file.xref.values.contains { if case .compressed = $0 { return true }; return false }
        if file.usesXrefStream || (prev == 0 && hasCompressed) {
            // A reconstructed file gets a complete table; otherwise only the changed objects.
            let xrefRef = allocate()
            let xrefOffset = out.count
            var entries: [Int: (UInt8, Int, Int)] = [:]
            if prev == 0 {
                for (n, e) in file.xref {
                    switch e {
                    case .offset(let o, let g): entries[n] = (1, o, g)
                    case .compressed(let s, let i): entries[n] = (2, s, i)
                    case .free: break
                    }
                }
                entries[0] = (0, 0, 65535)
            }
            for (n, o) in offsets { entries[n] = (1, o, bodies[n]!.0.generation) }
            entries[xrefRef.number] = (1, xrefOffset, 0)
            let nums = entries.keys.sorted()
            var index = [PDFObject](); var rows = Data()
            var i = 0
            while i < nums.count {
                var j = i
                while j + 1 < nums.count && nums[j + 1] == nums[j] + 1 { j += 1 }
                index += [.int(nums[i]), .int(j - i + 1)]
                for k in i...j {
                    let (t, a, b) = entries[nums[k]]!
                    rows.append(t)
                    rows.append(contentsOf: [UInt8((a >> 24) & 0xff), UInt8((a >> 16) & 0xff), UInt8((a >> 8) & 0xff), UInt8(a & 0xff)])
                    rows.append(contentsOf: [UInt8((b >> 8) & 0xff), UInt8(b & 0xff)])
                }
                i = j + 1
            }
            var d = PDFDict([("Type", .name("XRef")), ("Size", .int(nextNumber)), ("Index", .array(index)),
                             ("W", .array([.int(1), .int(4), .int(2)]))])
            for (k, v) in trailer.entries { d[k] = v }
            if prev > 0 { d["Prev"] = .int(prev) }
            out.append(contentsOf: Array("\(xrefRef.number) 0 obj\n".utf8))
            out.append(PDFWriter.serialize(.stream(d, rows)))
            out.append(contentsOf: Array("\nendobj\n".utf8))
            out.append(contentsOf: Array("startxref\n\(xrefOffset)\n%%EOF\n".utf8))
        } else {
            // A reconstructed file (prev == 0) gets a complete table with no /Prev, so readers never
            // fall back to its damaged one; otherwise only the changed objects.
            let xrefOffset = out.count
            var s = "xref\n"
            var all = [Int: (Int, Int)]()
            for (n, o) in offsets { all[n] = (o, bodies[n]!.0.generation) }
            if prev == 0 {
                for (n, e) in file.xref where all[n] == nil {
                    if case .offset(let o, let g) = e { all[n] = (o, g) }
                }
                s += "0 1\n0000000000 65535 f\r\n"
            }
            let nums = all.keys.sorted().filter { $0 > 0 }
            var i = 0
            while i < nums.count {
                var j = i
                while j + 1 < nums.count && nums[j + 1] == nums[j] + 1 { j += 1 }
                s += "\(nums[i]) \(j - i + 1)\n"
                for k in i...j {
                    let n = nums[k]
                    s += String(format: "%010d %05d n\r\n", all[n]!.0, all[n]!.1)
                }
                i = j + 1
            }
            out.append(contentsOf: Array(s.utf8))
            trailer["Size"] = .int(nextNumber)
            if prev > 0 { trailer["Prev"] = .int(prev) }
            out.append(contentsOf: Array("trailer\n".utf8))
            out.append(PDFWriter.serialize(.dict(trailer)))
            out.append(contentsOf: Array("\nstartxref\n\(xrefOffset)\n%%EOF\n".utf8))
        }
        return (out, offsets)
    }
}

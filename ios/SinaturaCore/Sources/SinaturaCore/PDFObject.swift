import Foundation

/// Reference to an indirect object: "12 0 R".
public struct PDFRef: Hashable, CustomStringConvertible {
    public let number: Int
    public let generation: Int
    public init(_ number: Int, _ generation: Int = 0) { self.number = number; self.generation = generation }
    public var description: String { "\(number) \(generation) R" }
}

/// A PDF dictionary that keeps key order, so rewritten objects look like the originals.
public struct PDFDict {
    public private(set) var keys: [String] = []
    private var values: [String: PDFObject] = [:]

    public init(_ pairs: [(String, PDFObject)] = []) { for (k, v) in pairs { self[k] = v } }

    public subscript(key: String) -> PDFObject? {
        get { values[key] }
        set {
            if let v = newValue {
                if values[key] == nil { keys.append(key) }
                values[key] = v
            } else if values.removeValue(forKey: key) != nil {
                keys.removeAll { $0 == key }
            }
        }
    }

    public var entries: [(String, PDFObject)] { keys.map { ($0, values[$0]!) } }
}

public indirect enum PDFObject {
    case null
    case bool(Bool)
    case int(Int)
    case real(Double)
    case string(Data)
    case name(String)
    case array([PDFObject])
    case dict(PDFDict)
    case stream(PDFDict, Data)
    case ref(PDFRef)

    public var dict: PDFDict? {
        switch self { case .dict(let d): return d; case .stream(let d, _): return d; default: return nil }
    }
    public var array: [PDFObject]? { if case .array(let a) = self { return a }; return nil }
    public var name: String? { if case .name(let n) = self { return n }; return nil }
    public var ref: PDFRef? { if case .ref(let r) = self { return r }; return nil }
    public var int: Int? {
        switch self { case .int(let i): return i; case .real(let r): return Int(r); default: return nil }
    }
    public var number: Double? {
        switch self { case .int(let i): return Double(i); case .real(let r): return r; default: return nil }
    }
    public var stringData: Data? { if case .string(let s) = self { return s }; return nil }

    /// Text string (PDFDocEncoding, or UTF-16BE with BOM).
    public var text: String? {
        guard let d = stringData else { return nil }
        if d.count >= 2, d[d.startIndex] == 0xFE, d[d.startIndex + 1] == 0xFF {
            return String(data: d.dropFirst(2), encoding: .utf16BigEndian)
        }
        return String(data: d, encoding: .isoLatin1)
    }

    /// Encodes a text string: plain Latin-1 when possible, otherwise UTF-16BE with a BOM.
    public static func text(_ s: String) -> PDFObject {
        if s.unicodeScalars.allSatisfy({ $0.value >= 0x20 && $0.value < 0x7f }) {
            return .string(Data(s.utf8))
        }
        var d = Data([0xFE, 0xFF])
        for u in s.utf16 { d.append(UInt8(u >> 8)); d.append(UInt8(u & 0xff)) }
        return .string(d)
    }
}

// MARK: - Serialization

enum PDFWriter {
    static func serialize(_ obj: PDFObject) -> Data {
        var out = Data(); write(obj, to: &out); return out
    }

    static func write(_ obj: PDFObject, to out: inout Data) {
        switch obj {
        case .null: out.append(contentsOf: Array("null".utf8))
        case .bool(let b): out.append(contentsOf: Array((b ? "true" : "false").utf8))
        case .int(let i): out.append(contentsOf: Array(String(i).utf8))
        case .real(let r): out.append(contentsOf: Array(formatReal(r).utf8))
        case .string(let s): writeString(s, to: &out)
        case .name(let n): writeName(n, to: &out)
        case .ref(let r): out.append(contentsOf: Array(r.description.utf8))
        case .array(let a):
            out.append(UInt8(ascii: "["))
            for (i, x) in a.enumerated() {
                if i > 0 { out.append(UInt8(ascii: " ")) }
                write(x, to: &out)
            }
            out.append(UInt8(ascii: "]"))
        case .dict(let d): writeDict(d, to: &out)
        case .stream(var d, let data):
            d["Length"] = .int(data.count)
            writeDict(d, to: &out)
            out.append(contentsOf: Array("\nstream\n".utf8))
            out.append(data)
            out.append(contentsOf: Array("\nendstream".utf8))
        }
    }

    static func writeDict(_ d: PDFDict, to out: inout Data) {
        out.append(contentsOf: Array("<<".utf8))
        for (k, v) in d.entries {
            writeName(k, to: &out)
            out.append(UInt8(ascii: " "))
            write(v, to: &out)
        }
        out.append(contentsOf: Array(">>".utf8))
    }

    static func formatReal(_ r: Double) -> String {
        if r == r.rounded() && abs(r) < 1e15 { return String(Int(r)) }
        var s = String(format: "%.4f", r)
        while s.hasSuffix("0") { s.removeLast() }
        if s.hasSuffix(".") { s.removeLast() }
        return s == "-0" ? "0" : s
    }

    static func writeName(_ n: String, to out: inout Data) {
        out.append(UInt8(ascii: "/"))
        for b in n.utf8 {
            if b < 0x21 || b > 0x7e || "#/()<>[]{}%".utf8.contains(b) {
                out.append(contentsOf: Array(String(format: "#%02X", b).utf8))
            } else { out.append(b) }
        }
    }

    static func writeString(_ s: Data, to out: inout Data) {
        out.append(UInt8(ascii: "("))
        for b in s {
            switch b {
            case UInt8(ascii: "("), UInt8(ascii: ")"), UInt8(ascii: "\\"):
                out.append(UInt8(ascii: "\\")); out.append(b)
            case 0x0d: out.append(contentsOf: Array("\\r".utf8))
            case 0x0a: out.append(contentsOf: Array("\\n".utf8))
            default: out.append(b)
            }
        }
        out.append(UInt8(ascii: ")"))
    }
}

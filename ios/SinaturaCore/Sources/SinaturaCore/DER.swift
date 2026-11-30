import Foundation

/// Minimal DER encoding and decoding, enough for CMS, X.509 fields and RFC 3161.
public enum DER {
    // MARK: Encoding

    public static func tlv(_ tag: UInt8, _ content: Data) -> Data {
        var out = Data([tag]); out.append(length(content.count)); out.append(content); return out
    }

    static func length(_ n: Int) -> Data {
        if n < 0x80 { return Data([UInt8(n)]) }
        var bytes = [UInt8](); var v = n
        while v > 0 { bytes.insert(UInt8(v & 0xff), at: 0); v >>= 8 }
        return Data([0x80 | UInt8(bytes.count)] + bytes)
    }

    public static func sequence(_ items: [Data]) -> Data { tlv(0x30, items.reduce(Data(), +)) }

    /// DER SET OF: elements sorted by their encoding.
    public static func set(_ items: [Data]) -> Data {
        tlv(0x31, items.sorted { $0.lexicographicallyPrecedes($1) }.reduce(Data(), +))
    }

    public static func integer(_ value: Int) -> Data {
        var bytes = [UInt8](); var v = value
        repeat { bytes.insert(UInt8(v & 0xff), at: 0); v >>= 8 } while v > 0
        if bytes[0] & 0x80 != 0 { bytes.insert(0, at: 0) }
        return tlv(0x02, Data(bytes))
    }

    /// INTEGER from big-endian unsigned bytes.
    public static func integer(unsigned bytes: Data) -> Data {
        var b = [UInt8](bytes)
        while b.count > 1 && b[0] == 0 && b[1] & 0x80 == 0 { b.removeFirst() }
        if b.isEmpty { b = [0] }
        if b[0] & 0x80 != 0 { b.insert(0, at: 0) }
        return tlv(0x02, Data(b))
    }

    public static func octetString(_ d: Data) -> Data { tlv(0x04, d) }
    public static let null = Data([0x05, 0x00])
    public static func bool(_ v: Bool) -> Data { tlv(0x01, Data([v ? 0xff : 0x00])) }

    public static func oid(_ dotted: String) -> Data {
        let parts = dotted.split(separator: ".").map { UInt64($0)! }
        var body = [UInt8(parts[0] * 40 + parts[1])]
        for p in parts.dropFirst(2) {
            var stack = [UInt8(p & 0x7f)]; var v = p >> 7
            while v > 0 { stack.insert(UInt8(v & 0x7f) | 0x80, at: 0); v >>= 7 }
            body += stack
        }
        return tlv(0x06, Data(body))
    }

    /// [n] EXPLICIT (constructed) or IMPLICIT constructed wrapper.
    public static func context(_ n: UInt8, constructed: Bool = true, _ content: Data) -> Data {
        tlv((constructed ? 0xa0 : 0x80) | n, content)
    }

    // MARK: Decoding

    public struct Node {
        public let tag: UInt8
        /// Full encoding (tag + length + content).
        public let raw: Data
        public let content: Data
        public var isConstructed: Bool { tag & 0x20 != 0 }

        public var children: [Node] { (try? DER.parseAll(content)) ?? [] }

        public func child(_ i: Int) -> Node? { let c = children; return i < c.count ? c[i] : nil }

        public var oidString: String? {
            guard tag == 0x06, !content.isEmpty else { return nil }
            let b = [UInt8](content)
            var parts = [String(Int(b[0]) / 40), String(Int(b[0]) % 40)]
            var v: UInt64 = 0
            for x in b.dropFirst() {
                v = (v << 7) | UInt64(x & 0x7f)
                if x & 0x80 == 0 { parts.append(String(v)); v = 0 }
            }
            return parts.joined(separator: ".")
        }

        public var intValue: Int? {
            guard tag == 0x02, content.count <= 8 else { return nil }
            return content.reduce(0) { ($0 << 8) | Int($1) }
        }
    }

    public enum Error: Swift.Error { case truncated }

    public static func parse(_ data: Data) throws -> Node {
        let (node, _) = try parse(data, at: data.startIndex)
        return node
    }

    public static func parseAll(_ data: Data) throws -> [Node] {
        var out = [Node](); var i = data.startIndex
        while i < data.endIndex {
            let (n, next) = try parse(data, at: i); out.append(n); i = next
        }
        return out
    }

    static func parse(_ data: Data, at start: Data.Index) throws -> (Node, Data.Index) {
        var i = start
        guard i < data.endIndex else { throw Error.truncated }
        let tag = data[i]; i += 1
        guard i < data.endIndex else { throw Error.truncated }
        var len = Int(data[i]); i += 1
        if len & 0x80 != 0 {
            let n = len & 0x7f; len = 0
            guard n <= 4, i + n <= data.endIndex else { throw Error.truncated }
            for _ in 0..<n { len = (len << 8) | Int(data[i]); i += 1 }
        }
        guard i + len <= data.endIndex else { throw Error.truncated }
        let content = Data(data[i..<(i + len)])
        let raw = Data(data[start..<(i + len)])
        return (Node(tag: tag, raw: raw, content: content), i + len)
    }
}

extension Data {
    var hex: String { map { String(format: "%02X", $0) }.joined() }

    init?(hex: String) {
        var bytes = [UInt8](); var it = hex.unicodeScalars.filter { !$0.properties.isWhitespace }.makeIterator()
        while let a = it.next() {
            let b = it.next() ?? "0"
            guard let v = UInt8(String(a) + String(b), radix: 16) else { return nil }
            bytes.append(v)
        }
        self.init(bytes)
    }
}

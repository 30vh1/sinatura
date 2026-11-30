import Foundation
#if canImport(CryptoKit)
import CryptoKit
#endif

/// Digest algorithms by OID. Uses CryptoKit on Apple platforms and the pure-Swift fallbacks elsewhere.
public enum Hash {
    public static let sha1OID = "1.3.14.3.2.26"
    public static let sha256OID = "2.16.840.1.101.3.4.2.1"
    public static let sha384OID = "2.16.840.1.101.3.4.2.2"
    public static let sha512OID = "2.16.840.1.101.3.4.2.3"

    public static func sha256(_ d: Data) -> Data {
        #if canImport(CryptoKit)
        return Data(CryptoKit.SHA256.hash(data: d))
        #else
        return SHA256.hash(d)
        #endif
    }

    public static func sha1(_ d: Data) -> Data {
        #if canImport(CryptoKit)
        return Data(Insecure.SHA1.hash(data: d))
        #else
        return SHA1.hash(d)
        #endif
    }

    /// Returns nil for algorithms this platform cannot compute.
    public static func digest(_ d: Data, oid: String) -> Data? {
        switch oid {
        case sha256OID: return sha256(d)
        case sha1OID: return sha1(d)
        #if canImport(CryptoKit)
        case sha384OID: return Data(SHA384.hash(data: d))
        case sha512OID: return Data(SHA512.hash(data: d))
        #endif
        default: return nil
        }
    }

    public static func name(oid: String) -> String {
        switch oid {
        case sha1OID: return "SHA-1"
        case sha256OID: return "SHA-256"
        case sha384OID: return "SHA-384"
        case sha512OID: return "SHA-512"
        default: return oid
        }
    }
}

/// Pure-Swift SHA-1, needed only for OCSP request certificate IDs (RFC 6960 default).
struct SHA1 {
    static func hash(_ data: Data) -> Data {
        var h: [UInt32] = [0x67452301, 0xEFCDAB89, 0x98BADCFE, 0x10325476, 0xC3D2E1F0]
        var m = [UInt8](data)
        let bits = UInt64(m.count) * 8
        m.append(0x80)
        while m.count % 64 != 56 { m.append(0) }
        for i in (0..<8).reversed() { m.append(UInt8((bits >> (UInt64(i) * 8)) & 0xff)) }
        var w = [UInt32](repeating: 0, count: 80)
        for o in stride(from: 0, to: m.count, by: 64) {
            for i in 0..<16 {
                w[i] = UInt32(m[o + 4 * i]) << 24 | UInt32(m[o + 4 * i + 1]) << 16 | UInt32(m[o + 4 * i + 2]) << 8 | UInt32(m[o + 4 * i + 3])
            }
            for i in 16..<80 { let x = w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16]; w[i] = (x << 1) | (x >> 31) }
            var a = h[0], b = h[1], c = h[2], d = h[3], e = h[4]
            for i in 0..<80 {
                let (f, k): (UInt32, UInt32)
                switch i {
                case 0..<20: (f, k) = ((b & c) | (~b & d), 0x5A827999)
                case 20..<40: (f, k) = (b ^ c ^ d, 0x6ED9EBA1)
                case 40..<60: (f, k) = ((b & c) | (b & d) | (c & d), 0x8F1BBCDC)
                default: (f, k) = (b ^ c ^ d, 0xCA62C1D6)
                }
                let t = ((a << 5) | (a >> 27)) &+ f &+ e &+ k &+ w[i]
                e = d; d = c; c = (b << 30) | (b >> 2); b = a; a = t
            }
            h[0] &+= a; h[1] &+= b; h[2] &+= c; h[3] &+= d; h[4] &+= e
        }
        var out = Data()
        for v in h { out.append(contentsOf: [UInt8(v >> 24), UInt8((v >> 16) & 0xff), UInt8((v >> 8) & 0xff), UInt8(v & 0xff)]) }
        return out
    }
}

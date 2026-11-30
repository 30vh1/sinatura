import Foundation

/// The parts of an X.509 certificate the signer and verifier need. Parsed from DER, no platform APIs.
public struct X509Certificate: Hashable {
    public let der: Data
    /// Content octets of the serialNumber INTEGER.
    public let serial: Data
    /// DER of the issuer Name.
    public let issuer: Data
    /// DER of the subject Name.
    public let subject: Data
    public let notBefore: Date
    public let notAfter: Date
    /// DER of SubjectPublicKeyInfo.
    public let subjectPublicKeyInfo: Data
    /// OID of the public key algorithm (rsaEncryption or id-ecPublicKey).
    public let keyAlgorithmOID: String
    /// Contents of the subjectPublicKey BIT STRING (PKCS#1 RSAPublicKey, or an X9.63 EC point).
    public let publicKeyBits: Data
    /// extnID -> extnValue contents.
    public let extensions: [String: Data]

    public static func == (a: X509Certificate, b: X509Certificate) -> Bool { a.der == b.der }
    public func hash(into h: inout Hasher) { h.combine(der) }

    public init(der: Data) throws {
        self.der = der
        let cert = try DER.parse(der)
        guard cert.tag == 0x30, let tbs = cert.child(0), tbs.tag == 0x30 else { throw X509Error.malformed }
        var f = tbs.children
        if f.first?.tag == 0xa0 { f.removeFirst() } // version
        guard f.count >= 6 else { throw X509Error.malformed }
        serial = f[0].content
        issuer = f[2].raw
        let validity = f[3].children
        guard validity.count == 2, let nb = DER.time(validity[0]), let na = DER.time(validity[1]) else { throw X509Error.malformed }
        notBefore = nb; notAfter = na
        subject = f[4].raw
        subjectPublicKeyInfo = f[5].raw
        let spki = f[5].children
        guard spki.count == 2, let algOID = spki[0].child(0)?.oidString, spki[1].tag == 0x03 else { throw X509Error.malformed }
        keyAlgorithmOID = algOID
        publicKeyBits = Data(spki[1].content.dropFirst())
        var ext = [String: Data]()
        if let e = f.first(where: { $0.tag == 0xa3 }), let list = e.child(0) {
            for x in list.children {
                let c = x.children
                guard let oid = c.first?.oidString, let value = c.last, value.tag == 0x04 else { continue }
                ext[oid] = value.content
            }
        }
        extensions = ext
    }

    public var subjectName: DistinguishedName { DistinguishedName(der: subject) }
    public var issuerName: DistinguishedName { DistinguishedName(der: issuer) }
    public var isSelfIssued: Bool { subject == issuer }

    /// The common name, or the whole subject when there is none.
    public var displayName: String { subjectName.commonName ?? subjectName.description }

    public var ocspURLs: [String] { accessLocations(method: "1.3.6.1.5.5.7.48.1") }
    public var caIssuersURLs: [String] { accessLocations(method: "1.3.6.1.5.5.7.48.2") }

    public var crlURLs: [String] {
        guard let v = extensions["2.5.29.31"], let n = try? DER.parse(v) else { return [] }
        return DER.uris(in: n).filter { $0.hasPrefix("http") }
    }

    private func accessLocations(method: String) -> [String] {
        guard let v = extensions["1.3.6.1.5.5.7.1.1"], let n = try? DER.parse(v) else { return [] }
        return n.children.compactMap { ad -> String? in
            let c = ad.children
            guard c.count == 2, c[0].oidString == method, c[1].tag == 0x86 else { return nil }
            return String(data: c[1].content, encoding: .ascii)
        }
    }

    public var isRSA: Bool { keyAlgorithmOID == "1.2.840.113549.1.1.1" }
    public var isEC: Bool { keyAlgorithmOID == "1.2.840.10045.2.1" }

    /// Whether `issuer` issued this certificate (by name; the signature is checked by the platform).
    public func isIssued(by issuer: X509Certificate) -> Bool { self.issuer == issuer.subject }
}

public enum X509Error: Error { case malformed }

/// An X.500 distinguished name, kept as (OID, value) pairs in order.
public struct DistinguishedName: CustomStringConvertible {
    public let attributes: [(oid: String, value: String)]

    public init(der: Data) {
        var attrs = [(String, String)]()
        if let n = try? DER.parse(der) {
            for rdn in n.children {
                for atv in rdn.children {
                    let c = atv.children
                    if c.count == 2, let oid = c[0].oidString { attrs.append((oid, DER.string(c[1]) ?? "")) }
                }
            }
        }
        attributes = attrs
    }

    public func value(_ oid: String) -> String? { attributes.first { $0.oid == oid }?.value }
    public var commonName: String? { value("2.5.4.3") }
    public var organization: String? { value("2.5.4.10") }
    public var country: String? { value("2.5.4.6") }

    public var description: String {
        let short = ["2.5.4.3": "CN", "2.5.4.10": "O", "2.5.4.11": "OU", "2.5.4.6": "C", "2.5.4.7": "L",
                     "2.5.4.8": "ST", "2.5.4.5": "SERIALNUMBER", "1.2.840.113549.1.9.1": "E", "2.5.4.42": "GN", "2.5.4.4": "SN"]
        return attributes.reversed().map { "\(short[$0.oid] ?? $0.oid)=\($0.value)" }.joined(separator: ", ")
    }
}

extension DER {
    /// Decodes the ASN.1 string types used in names.
    static func string(_ n: Node) -> String? {
        switch n.tag {
        case 0x0c, 0x13, 0x16, 0x1a, 0x12: return String(data: n.content, encoding: .utf8)
        case 0x14: return String(data: n.content, encoding: .isoLatin1)
        case 0x1e: return String(data: n.content, encoding: .utf16BigEndian)
        case 0x1c:
            var s = ""; let b = [UInt8](n.content)
            for i in stride(from: 0, to: b.count - 3, by: 4) {
                let v = UInt32(b[i]) << 24 | UInt32(b[i + 1]) << 16 | UInt32(b[i + 2]) << 8 | UInt32(b[i + 3])
                if let u = Unicode.Scalar(v) { s.unicodeScalars.append(u) }
            }
            return s
        default: return nil
        }
    }

    /// UTCTime / GeneralizedTime.
    static func time(_ n: Node) -> Date? {
        guard var s = String(data: n.content, encoding: .ascii) else { return nil }
        if n.tag == 0x17 {
            guard let yy = Int(s.prefix(2)) else { return nil }
            s = (yy >= 50 ? "19" : "20") + s
        } else if n.tag != 0x18 { return nil }
        // Drop fractional seconds.
        if let dot = s.firstIndex(of: ".") {
            let rest = s[dot...].drop { $0 == "." || $0.isNumber }
            s = String(s[..<dot]) + rest
        }
        var tz = TimeZone(identifier: "UTC")!
        if s.hasSuffix("Z") { s.removeLast() }
        else if let sign = s.lastIndex(where: { $0 == "+" || $0 == "-" }) {
            let off = s[s.index(after: sign)...]
            if off.count == 4, let hh = Int(off.prefix(2)), let mm = Int(off.suffix(2)) {
                tz = TimeZone(secondsFromGMT: (s[sign] == "-" ? -1 : 1) * (hh * 3600 + mm * 60)) ?? tz
            }
            s = String(s[..<sign])
        }
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = tz
        f.dateFormat = s.count == 12 ? "yyyyMMddHHmm" : "yyyyMMddHHmmss"
        return f.date(from: s)
    }

    /// Every uniformResourceIdentifier GeneralName ([6] IMPLICIT IA5String) found inside a structure.
    static func uris(in n: Node) -> [String] {
        if n.tag == 0x86 { return [String(data: n.content, encoding: .ascii)].compactMap { $0 } }
        guard n.isConstructed else { return [] }
        return n.children.flatMap { uris(in: $0) }
    }

    static func generalizedTime(_ d: Date) -> Data {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = TimeZone(identifier: "UTC")
        f.dateFormat = "yyyyMMddHHmmss'Z'"
        return tlv(0x18, Data(f.string(from: d).utf8))
    }
}

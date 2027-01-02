import Foundation
import Security

/// This phone's own key and certificate, kept in the keychain. The TV remembers the certificate
/// when you type the pairing code, which is how it knows later commands come from you.
final class Identity {
    let sec: sec_identity_t
    let key: SecKey
    let modulus: [UInt8], exponent: [UInt8]

    private static let label = "za.co.tvremote.identity"

    private init(_ id: SecIdentity) throws {
        var k: SecKey?, c: SecCertificate?
        guard SecIdentityCopyPrivateKey(id, &k) == errSecSuccess, SecIdentityCopyCertificate(id, &c) == errSecSuccess,
              let key = k, let cert = c, let s = sec_identity_create(id), let pub = Identity.rsa(SecCertificateCopyData(cert) as Data)
        else { throw TvError.msg("Could not use this phone's key") }
        self.key = key
        sec = s
        (modulus, exponent) = pub
    }

    static func load(_ store: Store) throws -> Identity {
        if let b = store.get("id.cert"), let d = Data(base64Encoded: b), let id = find(d), let me = try? Identity(id) { return me }
        let tag = Data((label + UUID().uuidString).utf8)
        var priv: [CFString: Any] = [kSecAttrIsPermanent: true, kSecAttrApplicationTag: tag, kSecAttrLabel: label]
        #if os(iOS)
        priv[kSecAttrAccessible] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        #endif
        var err: Unmanaged<CFError>?
        guard let key = SecKeyCreateRandomKey([kSecAttrKeyType: kSecAttrKeyTypeRSA, kSecAttrKeySizeInBits: 2048, kSecPrivateKeyAttrs: priv] as [CFString: Any] as CFDictionary, &err)
        else { throw TvError.msg("Could not create this phone's key. \(err?.takeRetainedValue().localizedDescription ?? "")") }
        let der = try selfSigned(key)
        guard let cert = SecCertificateCreateWithData(nil, der as CFData) else { throw TvError.msg("Could not create this phone's certificate") }
        var add: [CFString: Any] = [kSecClass: kSecClassCertificate, kSecValueRef: cert, kSecAttrLabel: label]
        #if os(iOS)
        add[kSecAttrAccessible] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        #endif
        let st = SecItemAdd(add as CFDictionary, nil)
        guard st == errSecSuccess || st == errSecDuplicateItem, let id = find(der) else { throw TvError.msg("Could not save this phone's key (\(st))") }
        store.put("id.cert", der.base64EncodedString())
        return try Identity(id)
    }

    private static func find(_ der: Data) -> SecIdentity? {
        #if os(macOS)
        guard let c = SecCertificateCreateWithData(nil, der as CFData) else { return nil }
        var i: SecIdentity?
        return SecIdentityCreateWithCertificate(nil, c, &i) == errSecSuccess ? i : nil
        #else
        var r: CFTypeRef?
        let q: [CFString: Any] = [kSecClass: kSecClassIdentity, kSecReturnRef: true, kSecMatchLimit: kSecMatchLimitAll]
        guard SecItemCopyMatching(q as CFDictionary, &r) == errSecSuccess, let all = r as? [SecIdentity] else { return nil }
        return all.first { i in
            var c: SecCertificate?
            return SecIdentityCopyCertificate(i, &c) == errSecSuccess && c.map { SecCertificateCopyData($0) as Data == der } == true
        }
        #endif
    }

    // ---- certificate writing and reading ----

    private static func tlv(_ tag: UInt8, _ parts: [UInt8]...) -> [UInt8] {
        let b = parts.flatMap { $0 }, n = b.count
        let len: [UInt8] = n < 128 ? [UInt8(n)] : n < 256 ? [0x81, UInt8(n)] : [0x82, UInt8(n >> 8), UInt8(n & 255)]
        return [tag] + len + b
    }

    private static func selfSigned(_ key: SecKey) throws -> Data {
        guard let pk = SecKeyCopyPublicKey(key), let raw = SecKeyCopyExternalRepresentation(pk, nil) as Data? else { throw TvError.msg("Could not read this phone's key") }
        let rsaOid: [UInt8] = [0x06, 9, 0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 1, 1]
        let alg = tlv(0x30, rsaOid + [11], [5, 0])
        let name = tlv(0x30, tlv(0x31, tlv(0x30, [6, 3, 0x55, 4, 3], tlv(0x0c, Array("TV Remote".utf8)))))
        let dates = tlv(0x30, tlv(0x17, Array("200101000000Z".utf8)), tlv(0x17, Array("491231235959Z".utf8)))
        let spki = tlv(0x30, tlv(0x30, rsaOid + [1], [5, 0]), tlv(3, [0], Array(raw)))
        let serial = [UInt8.random(in: 1...127)] + (0..<7).map { _ in UInt8.random(in: 0...255) }
        let tbs = tlv(0x30, tlv(0xa0, tlv(2, [2])), tlv(2, serial), alg, name, dates, name, spki)
        guard let sig = SecKeyCreateSignature(key, .rsaSignatureMessagePKCS1v15SHA256, Data(tbs) as CFData, nil) as Data? else { throw TvError.msg("Could not sign this phone's certificate") }
        return Data(tlv(0x30, tbs, alg, tlv(3, [0], Array(sig))))
    }

    /// The two numbers of a certificate's RSA key.
    static func rsa(_ der: Data) -> ([UInt8], [UInt8])? {
        guard let c = SecCertificateCreateWithData(nil, der as CFData), let k = SecCertificateCopyKey(c),
              (SecKeyCopyAttributes(k) as? [CFString: Any])?[kSecAttrKeyType] as? String == kSecAttrKeyTypeRSA as String,
              let raw = SecKeyCopyExternalRepresentation(k, nil) as Data? else { return nil }
        let b = [UInt8](raw)
        var p = 0
        func head(_ t: UInt8) -> Int? {
            guard p + 1 < b.count, b[p] == t else { return nil }
            var n = Int(b[p + 1]); p += 2
            if n > 127 { let m = n & 127; guard m < 4, p + m <= b.count else { return nil }; n = b[p..<p + m].reduce(0) { $0 << 8 | Int($1) }; p += m }
            return p + n <= b.count ? n : nil
        }
        func int() -> [UInt8]? { guard let n = head(2) else { return nil }; defer { p += n }; return Array(b[p..<p + n].drop { $0 == 0 }) }
        guard head(0x30) != nil, let n = int(), let e = int() else { return nil }
        return (n, e)
    }

    // ---- the same key, for plain Android's debug bridge ----

    func adbPublicKey() -> String {
        var n = [UInt32](repeating: 0, count: 64)
        for (i, x) in modulus.reversed().enumerated() where i < 256 { n[i / 4] |= UInt32(x) << UInt32(8 * (i % 4)) }
        var inv: UInt32 = 1
        for _ in 0..<5 { inv = inv &* (2 &- n[0] &* inv) }
        var r = [UInt32](repeating: 0, count: 64)
        r[0] = 1
        for _ in 0..<4096 { // doubles r, modulo n
            var carry: UInt32 = 0
            for i in 0..<64 { let t = r[i] >> 31; r[i] = r[i] << 1 | carry; carry = t }
            var big = carry == 1
            if !big { big = true; for i in (0..<64).reversed() where r[i] != n[i] { big = r[i] > n[i]; break } }
            if big { var borrow: Int64 = 0; for i in 0..<64 { var d = Int64(r[i]) - Int64(n[i]) - borrow; borrow = d < 0 ? 1 : 0; if d < 0 { d += 1 << 32 }; r[i] = UInt32(d) } }
        }
        var d = Data()
        for w in [64, 0 &- inv] + n + r + [65537] { withUnsafeBytes(of: w.littleEndian) { d.append(contentsOf: $0) } }
        return d.base64EncodedString() + " tv@remote"
    }

    func adbSign(_ token: [UInt8]) throws -> Data {
        guard let s = SecKeyCreateSignature(key, .rsaSignatureDigestPKCS1v15SHA1, Data(token) as CFData, nil) as Data? else { throw TvError.msg("Could not sign in to the TV") }
        return s
    }
}

import Foundation
import CZlib

enum Inflate {
    static func inflate(_ input: Data) throws -> Data {
        if input.isEmpty { return Data() }
        var stream = z_stream()
        guard inflateInit_(&stream, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size)) == Z_OK else {
            throw PDFError.malformed("zlib init failed")
        }
        defer { inflateEnd(&stream) }
        var src = [UInt8](input)
        var out = Data()
        var chunk = [UInt8](repeating: 0, count: 64 * 1024)
        let status: Int32 = src.withUnsafeMutableBufferPointer { inBuf in
            stream.next_in = inBuf.baseAddress
            stream.avail_in = uInt(inBuf.count)
            var rc: Int32 = Z_OK
            repeat {
                rc = chunk.withUnsafeMutableBufferPointer { outBuf -> Int32 in
                    stream.next_out = outBuf.baseAddress
                    stream.avail_out = uInt(outBuf.count)
                    let r = CZlib.inflate(&stream, Z_NO_FLUSH)
                    out.append(outBuf.baseAddress!, count: outBuf.count - Int(stream.avail_out))
                    return r
                }
            } while rc == Z_OK && (stream.avail_in > 0 || stream.avail_out == 0)
            return rc
        }
        // Some writers leave off the end of the stream; accept what was decoded.
        guard status == Z_STREAM_END || status == Z_OK || (status == Z_BUF_ERROR && !out.isEmpty) else {
            throw PDFError.malformed("zlib error \(status)")
        }
        return out
    }
}

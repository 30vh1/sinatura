"""Generates the test PDFs. Run from this folder: python3 make_fixtures.py"""
import io, zlib
from reportlab.pdfgen import canvas
from reportlab.lib.pagesizes import A4, landscape
from pypdf import PdfReader, PdfWriter


def classic():
    buf = io.BytesIO()
    c = canvas.Canvas(buf, pagesize=A4)
    for i in range(2):
        c.setFont("Helvetica", 24)
        c.drawString(72, 760, f"Sinatura test page {i + 1}")
        c.showPage()
    c.save()
    open("classic.pdf", "wb").write(buf.getvalue())
    return buf.getvalue()


def rotated(src):
    r = PdfReader(io.BytesIO(src))
    w = PdfWriter()
    for p in r.pages:
        p.rotate(90)
        w.add_page(p)
    w.write("rotated.pdf")


def xref_stream():
    """PDF 1.5 with an object stream and a compressed xref stream using the PNG Up predictor."""
    content = b"BT /F1 24 Tf 72 760 Td (Object streams) Tj ET"
    objs_in_stream = {
        1: b"<</Type/Catalog/Pages 2 0 R>>",
        2: b"<</Type/Pages/Kids[3 0 R]/Count 1/MediaBox[0 0 595 842]>>",
        3: b"<</Type/Page/Parent 2 0 R/Contents 4 0 R/Resources<</Font<</F1 5 0 R>>>>>>",
        5: b"<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>",
    }
    header = b" ".join(f"{n} {0}".encode() for n in objs_in_stream)  # offsets patched below
    body = b""; offs = []
    for n, o in objs_in_stream.items():
        offs.append((n, len(body))); body += o + b"\n"
    header = b" ".join(f"{n} {off}".encode() for n, off in offs) + b"\n"
    objstm = zlib.compress(header + body)
    out = bytearray(b"%PDF-1.5\n%\xe2\xe3\xcf\xd3\n")
    offsets = {}
    offsets[4] = len(out)
    out += b"4 0 obj\n<</Length %d>>\nstream\n" % len(content) + content + b"\nendstream\nendobj\n"
    offsets[6] = len(out)
    out += b"6 0 obj\n<</Type/ObjStm/N %d/First %d/Filter/FlateDecode/Length %d>>\nstream\n" % (
        len(objs_in_stream), len(header), len(objstm)) + objstm + b"\nendstream\nendobj\n"
    xref_off = len(out)
    rows = []
    for n in range(0, 8):
        if n == 0: rows.append((0, 0, 65535))
        elif n in objs_in_stream: rows.append((2, 6, list(objs_in_stream).index(n)))
        elif n in offsets: rows.append((1, offsets[n], 0))
        elif n == 7: rows.append((1, xref_off, 0))
    raw = b"".join(bytes([t]) + f2.to_bytes(4, "big") + f3.to_bytes(2, "big") for t, f2, f3 in rows)
    # PNG Up predictor, 7 columns
    pred = bytearray(); prev = bytes(7)
    for i in range(0, len(raw), 7):
        row = raw[i:i + 7]
        pred += b"\x02" + bytes((row[k] - prev[k]) & 0xff for k in range(7)); prev = row
    data = zlib.compress(bytes(pred))
    out += (b"7 0 obj\n<</Type/XRef/Size 8/W[1 4 2]/Root 1 0 R/Filter/FlateDecode"
            b"/DecodeParms<</Predictor 12/Columns 7>>/Length %d>>\nstream\n" % len(data)) + data + b"\nendstream\nendobj\n"
    out += b"startxref\n%d\n%%%%EOF\n" % xref_off
    open("xrefstream.pdf", "wb").write(out)


if __name__ == "__main__":
    rotated(classic())
    xref_stream()

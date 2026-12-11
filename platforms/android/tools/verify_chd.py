# SPDX-License-Identifier: GPL-3.0+
"""MatePad fork: check a CHD written by ChdWriter against the source ISO.

A line-by-line port of libchdr's v5 reader (3rdparty/libchdr/src: libchdr_chd.c decompress_v5_map,
libchdr_huffman.c import_tree_rle / assign_canonical_codes / build_lookup_table / decode_one,
libchdr_bitstream.c), so it fails wherever libchdr would.
usage: python verify_chd.py image.chd image.iso
"""
import struct, sys, zlib


class Bits:
    def __init__(s, data):
        s.d, s.off, s.buf, s.bits = data, 0, 0, 0

    def peek(s, n):
        if n == 0:
            return 0
        if n > s.bits:
            while s.bits <= 24:
                if s.off < len(s.d):
                    s.buf |= s.d[s.off] << (24 - s.bits)
                s.off += 1
                s.bits += 8
        return (s.buf & 0xFFFFFFFF) >> (32 - n)

    def remove(s, n):
        s.buf = (s.buf << n) & 0xFFFFFFFF
        s.bits -= n

    def read(s, n):
        r = s.peek(n)
        s.remove(n)
        return r

    def overflow(s):
        return (s.off - s.bits // 8) > len(s.d)


class Huff:
    def __init__(s, numcodes, maxbits):
        s.n, s.maxbits = numcodes, maxbits
        s.nb = [0] * numcodes
        s.code = [0] * numcodes

    def import_rle(s, bb):
        numbits = 5 if s.maxbits >= 16 else (4 if s.maxbits >= 8 else 3)
        cur = 0
        while cur < s.n:
            nb = bb.read(numbits)
            if nb != 1:
                s.nb[cur] = nb; cur += 1
            else:
                nb = bb.read(numbits)
                if nb == 1:
                    s.nb[cur] = nb; cur += 1
                else:
                    rep = bb.read(numbits) + 3
                    assert rep + cur <= s.n, "rle overrun"
                    for _ in range(rep):
                        s.nb[cur] = nb; cur += 1
        assert cur == s.n
        histo = [0] * 33
        for b in s.nb:
            assert b <= s.maxbits
            histo[b] += 1
        start = 0
        for L in range(32, 0, -1):
            nxt = (start + histo[L]) >> 1
            assert L == 1 or nxt * 2 == start + histo[L], "inconsistent tree"
            histo[L] = start
            start = nxt
        for i in range(s.n):
            if s.nb[i] > 0:
                s.code[i] = histo[s.nb[i]]; histo[s.nb[i]] += 1
        s.lut = [None] * (1 << s.maxbits)
        for i in range(s.n):
            if s.nb[i] > 0:
                shift = s.maxbits - s.nb[i]
                base = s.code[i] << shift
                for j in range(1 << shift):
                    s.lut[base + j] = (i, s.nb[i])

    def decode(s, bb):
        sym, nb = s.lut[bb.peek(s.maxbits)]
        bb.remove(nb)
        return sym


def crc16(data):
    crc = 0xFFFF
    for b in data:
        crc ^= b << 8
        for _ in range(8):
            crc = ((crc << 1) ^ 0x1021) if crc & 0x8000 else (crc << 1)
            crc &= 0xFFFF
    return crc


def main(chd_path, iso_path):
    f = open(chd_path, "rb").read()
    iso = open(iso_path, "rb").read()
    assert f[:8] == b"MComprHD"
    length, version = struct.unpack(">II", f[8:16])
    assert length == 124 and version == 5
    comp = struct.unpack(">4I", f[16:32])
    logical, mapoff, metaoff = struct.unpack(">QQQ", f[32:56])
    hunkbytes, unitbytes = struct.unpack(">II", f[56:64])
    assert comp[0] == struct.unpack(">I", b"zlib")[0]
    assert logical == len(iso), (logical, len(iso))
    hunkcount = (logical + hunkbytes - 1) // hunkbytes
    mapbytes = struct.unpack(">I", f[mapoff:mapoff + 4])[0]
    firstoffs = int.from_bytes(f[mapoff + 4:mapoff + 10], "big")
    mapcrc = struct.unpack(">H", f[mapoff + 10:mapoff + 12])[0]
    lengthbits, selfbits, parentbits = f[mapoff + 12], f[mapoff + 13], f[mapoff + 14]
    assert mapoff + mapbytes < len(f), "map runs to end of file (libchdr rejects)"
    bb = Bits(f[mapoff + 16:mapoff + 16 + mapbytes])
    h = Huff(16, 8)
    h.import_rle(bb)
    types, rep, last = [], 0, 0
    for _ in range(hunkcount):
        if rep > 0:
            types.append(last); rep -= 1
        else:
            v = h.decode(bb)
            if v == 7:
                types.append(last); rep = 2 + h.decode(bb)
            elif v == 8:
                types.append(last); rep = 2 + 16 + (h.decode(bb) << 4); rep += h.decode(bb)
            else:
                types.append(v); last = v
    raw = bytearray()
    entries = []
    cur = firstoffs
    for i in range(hunkcount):
        t, off, ln, crc = types[i], cur, 0, 0
        if t in (0, 1, 2, 3):
            ln = bb.read(lengthbits); cur += ln; crc = bb.read(16)
        elif t == 4:
            ln = hunkbytes; cur += ln; crc = bb.read(16)
        elif t == 5:
            off = bb.read(selfbits)
        else:
            raise AssertionError("unexpected type %d" % t)
        entries.append((t, ln, off, crc))
        raw += bytes([t]) + ln.to_bytes(3, "big") + off.to_bytes(6, "big") + crc.to_bytes(2, "big")
    assert crc16(raw) == mapcrc, "map crc mismatch"

    def hunk(i):
        t, ln, off, crc = entries[i]
        if t == 0:
            d = zlib.decompressobj(-15).decompress(f[off:off + ln])
        elif t == 4:
            d = f[off:off + ln]
        else:
            return hunk(off)
        assert len(d) == hunkbytes, (i, len(d))
        assert crc16(d) == crc, "hunk %d crc" % i
        return d

    out = bytearray()
    for i in range(hunkcount):
        out += hunk(i)
    assert bytes(out[:logical]) == iso, "data mismatch"
    counts = {t: types.count(t) for t in set(types)}
    print("OK: %d hunks, types %s, %d -> %d bytes (%.1f%%)" % (hunkcount, counts, len(iso), len(f), 100.0 * len(f) / len(iso)))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])

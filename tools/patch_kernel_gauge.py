#!/usr/bin/env python3
"""Patch the prebuilt Q5 kernel (Innioasis j5052 3.10.54, xz zImage) inside a boot.img.

usage: patch_kernel_gauge.py <in boot.img> <out boot.img>

Change (one ARM immediate, checked against the original word first):
  c062b740 Sync_UI_Percentage_to_Real (inlined in mt_battery_update_status)
                                 cmp ip,#6 -> cmp ip,ip    shown % follows the gauge every update
                                 instead of every 7th (stale % after a long sleep)

The kernel is recompressed with the options that reproduce the original stream byte for byte
(xz --check=crc32 --arm --lzma2=preset=6,dict=32MiB); the shorter stream is followed by XZ
stream padding so the size word the zImage stub reads stays in place.
"""
import hashlib, lzma, struct, subprocess, sys

BASE = 0xc0008000
PATCHES = [
    (0xc062b740, 0xe35c0006, 0xe15c000c),
]

def main(src, dst):
    boot = bytearray(open(src, 'rb').read())
    ksz, rsz, ssz, page = (struct.unpack('<I', boot[o:o + 4])[0] for o in (8, 16, 24, 36))
    kern = bytearray(boot[page:page + ksz])
    assert kern[8:14] == b'KERNEL', 'no MTK kernel header'
    z = kern[512:]
    off = None
    i = -1
    while True:  # the first xz magic is the decoder's own constant: take the one that decodes
        i = z.find(b'\xfd7zXZ\x00', i + 1)
        if i < 0:
            break
        d = lzma.LZMADecompressor(format=lzma.FORMAT_XZ)
        try:
            img = d.decompress(bytes(z[i:]))
        except lzma.LZMAError:
            continue
        if d.eof:
            off, end = i, len(z) - len(d.unused_data)
            break
    assert off is not None, 'xz stream not found'
    L = end - off
    assert struct.unpack('<I', z[end:end + 4])[0] == len(img)
    img = bytearray(img)
    for a, old, new in PATCHES:
        cur = struct.unpack('<I', img[a - BASE:a - BASE + 4])[0]
        assert cur == old, '%#x: %#x, expected %#x' % (a, cur, old)
        img[a - BASE:a - BASE + 4] = struct.pack('<I', new)
    xz = subprocess.run(['xz', '--check=crc32', '--arm', '--lzma2=preset=6,dict=32MiB', '-c'],
                        input=bytes(img), capture_output=True, check=True).stdout
    assert len(xz) <= L and (L - len(xz)) % 4 == 0, 'recompressed kernel does not fit'
    z[off:end] = xz + b'\0' * (L - len(xz))
    d = lzma.LZMADecompressor(format=lzma.FORMAT_XZ)
    assert d.decompress(bytes(z[off:end])) == bytes(img) and d.eof
    kern[512:] = z
    boot[page:page + ksz] = kern
    roff = page + (ksz + page - 1) // page * page
    h = hashlib.sha1()
    for part, n in ((bytes(kern), ksz), (bytes(boot[roff:roff + rsz]), rsz), (b'', ssz)):
        h.update(part); h.update(struct.pack('<I', n))
    boot[576:596] = h.digest()
    open(dst, 'wb').write(boot)
    print('%s: md5 %s' % (dst, hashlib.md5(boot).hexdigest()))

if __name__ == '__main__':
    main(*sys.argv[1:3])

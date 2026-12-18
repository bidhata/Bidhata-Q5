#!/usr/bin/env python3
# Checks q5layout.py on fake backups (sparse files, a few KiB on disk). Run: python3 test_q5layout.py
import contextlib, hashlib, io, os, shutil, struct, subprocess, sys, tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import q5layout  # noqa: E402

DUMP_START, DUMP_LEN = 0x800000, 0x61800000
# partition entries only; the rest of each sector is zero. Stock TIMMKOO MBR and EBR1, and the
# EBR1 that install.bat writes (sha256 da422776...).
MBR = bytes.fromhex('000000000500000000040000ffffffff00000000830000000048000000500000'
                    '00000000830000000098000000500000000000008300000000ec010000300000')
EBR1_STOCK = bytes.fromhex('00000000830000000084020000a01900000000008300000000241c0000f003000000000083'
                           '00000000142000ffebdfff00000000000000000000000000000000')
EBR1_BIDHATA = bytes.fromhex('00000000830000000084020000d01d0000000000830000000054200000f00300000000008300'
                             '000000442400ffbbdbff00000000000000000000000000000000')


def sector(entries):
    return b'\0' * 0x1BE + entries.ljust(64, b'\0') + b'\x55\xaa'


LK = struct.pack('<II32s', 0x58881688, 0x40000, b'LK').ljust(512, b'\xff')
LK_HEAD_SHA = hashlib.sha256(LK.ljust(0x40000, b'\0')).hexdigest()


def make(folder, base, head=True, ebr1=EBR1_STOCK, ebr_lba=0x400):
    """A backup of a player whose MBR is at mtkclient address `base`."""
    os.makedirs(folder)
    mbr = bytearray(MBR)
    struct.pack_into('<I', mbr, 8, ebr_lba)
    blobs = {base: sector(bytes(mbr)), base + ebr_lba * 512: sector(ebr1), base + 0x1D20000: LK,
             base + 0x400000: b'nvram'}
    files = [('q5-backup.bin', DUMP_START, DUMP_LEN)] + ([('head.bin', 0, DUMP_START)] if head else [])
    for name, start, size in files:
        with open(os.path.join(folder, name), 'wb') as f:
            f.truncate(size)
            for addr, data in blobs.items():
                if start <= addr < start + size:
                    f.seek(addr - start)
                    f.write(data)
    with open(os.path.join(folder, 'preloader.bin'), 'wb') as f:
        f.write(b'\0' * 64 + b'preloader_eastaeon82_wet_kk\0')


def read(folder, name):
    p = os.path.join(folder, name)
    if not os.path.exists(p):
        return None
    with open(p, 'rb') as f:
        return f.read()


def main():
    tmp = tempfile.mkdtemp()
    q5layout.LK_STOCK = LK_HEAD_SHA      # the real lk can't live in this repo
    fails = 0
    # name, make() arguments, expected layout and bootloader, nvram.bin cut from the dump?
    cases = [
        ('stock player', dict(base=DUMP_START), 'stock', 'stock', True),
        ('stock player, old backup', dict(base=DUMP_START, head=False), 'stock', 'stock', True),
        ('Bidhata player', dict(base=DUMP_START, ebr1=EBR1_BIDHATA), 'bidhata', 'stock', True),
        ('table at 0', dict(base=0), 'unknown', 'other', False),
        ('table at 0, old backup', dict(base=0, head=False), 'unknown', 'other', False),
        ('stock EBR1 at another address', dict(base=DUMP_START, ebr_lba=0x800), 'unknown', 'stock', False),
    ]
    try:
        for name, kw, want_layout, want_lk, want_nvram in cases:
            d = os.path.join(tmp, str(len(os.listdir(tmp))))
            make(d, **kw)
            with contextlib.redirect_stdout(io.StringIO()):
                q5layout.main(d)
            layout = read(d, 'layout.txt').decode().strip()
            lk = read(d, 'bootloader.txt').decode().strip()
            nvram = read(d, 'nvram.bin')
            ok = (layout, lk) == (want_layout, want_lk) and (nvram is not None) == want_nvram
            if want_nvram:
                ok = ok and nvram[:5] == b'nvram' and len(nvram) == 0x500000
            ok = ok and read(d, 'partitions.txt') is not None and read(d, 'SHA256SUMS.txt') is not None
            print('%s  %s: layout %s, bootloader %s' % ('ok  ' if ok else 'FAIL', name, layout, lk))
            fails += not ok

        # issue #1 (Q5-WV8.02): lk, boot, recovery and logo all sit 0x380000 above ours, so the
        # table is expected at 0xb80000. It must be found and reported, and still not installable.
        d = os.path.join(tmp, 'shifted')
        make(d, base=0xB80000)
        with contextlib.redirect_stdout(io.StringIO()):
            q5layout.main(d)
        rep = read(d, 'partitions.txt').decode()
        ok = ('MBR at 0xb80000, EBR1 at 0xc00000' in rep and read(d, 'ebr1.bin') == sector(EBR1_STOCK)
              and read(d, 'layout.txt').strip() == b'unknown' and read(d, 'nvram.bin') is None)
        print('%s  table at 0xb80000: found and reported, layout unknown' % ('ok  ' if ok else 'FAIL'))
        fails += not ok

        # install.bat on an older backup: --check writes the results and changes nothing else
        d = os.path.join(tmp, 'check')
        make(d, base=0, head=False)
        for name in ('SHA256SUMS.txt', 'nvram.bin', 'ebr1.bin', 'lk-head.bin'):
            with open(os.path.join(d, name), 'wb') as f:
                f.write(b'old ' + name.encode())
        before = {n: read(d, n) for n in os.listdir(d) if n != 'q5-backup.bin'}
        subprocess.check_call([sys.executable, os.path.join(HERE, 'q5layout.py'), '--check', d],
                              stdout=subprocess.DEVNULL)
        changed = [n for n, v in before.items() if read(d, n) != v]
        ok = not changed and read(d, 'layout.txt').strip() == b'unknown' and read(d, 'partitions.txt')
        print('%s  --check on an old backup: left alone%s' % ('ok  ' if ok else 'FAIL',
              '' if not changed else ', but changed ' + ', '.join(changed)))
        fails += not ok
    finally:
        shutil.rmtree(tmp)
    return 1 if fails else 0


if __name__ == '__main__':
    sys.exit(main())

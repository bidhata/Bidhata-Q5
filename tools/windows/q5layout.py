#!/usr/bin/env python3
# Works out where things are in a backup made by backup.bat, instead of assuming the layout of
# the Q5s Bidhata was developed on. Run by backup.bat:  q5layout.py <backup folder>
# install.bat, restore-stock.bat and layout.bat run it with --check on existing backups: that
# writes the .txt results (and ebr1.bin if missing or different) and leaves the other files and
# SHA256SUMS.txt alone.
#
# MediaTek puts the partition table (MBR) at linear address 20 MiB. mtkclient addresses the
# eMMC's user area, which starts after the chip's boot1 + boot2 + RPMB areas, so the MBR sits
# at 0x1400000 minus their size: 0x800000 on the players Bidhata was made on (4 + 4 + 4 MiB),
# 0xb80000 on issue #1's (RPMB 512 KiB). Preloader, lk and the kernel all subtract the same
# amount at run time, so every partition moves by the same shift. This script finds the MBR,
# follows it to EBR1, finds the bootloader (lk) by its MediaTek header, and writes:
#   layout.txt      stock | bidhata | unknown   (unknown: the scripts must not write)
#   base.txt        where the MBR is (known layouts only); install/restore add base - 0x800000
#   bootloader.txt  stock | other | misplaced | notfound   (other: a different lk where the
#                   table says lk is; misplaced: an lk somewhere else)
#   ebr1.bin, lk-head.bin           cut from the dump where they were found
#   nvram.bin, protect_f/_s.bin     the calibration, cut from the dump (known layouts only)
#   partitions.txt  the map it found; no personal data, safe to attach to a GitHub Issue
#   SHA256SUMS.txt
# Standard library only (runs on mtkclient's Python on Windows).
import hashlib, os, re, struct, sys

DUMP_START = 0x800000          # q5-backup.bin starts here (mtkclient address)
DUMP_LEN = 0x61800000
HEAD_LEN = 0x800000            # head.bin = 0 .. 0x800000 (newer backups only)
SECTOR = 512

EBR1_KNOWN = {
    '90f5a95a907f63e57ec2a60598fbec39aa06308f730a8e72def39838a67582da': 'stock',
    'da42277648117244a0f2c99eb5bd6ddf9602a39bca79572435bdf4db97207776': 'bidhata',
    # T-ROM 5.0's own table, which Bidhata used before 0.4.8
    'd3362e430dd0209376f3978633ff0ea2cc1402885341778f3d4aa8ca0365c8a2': 'bidhata',
}
LK_STOCK = '0993ac6257fe3d3726b2733cef81f100377e0dbd30679f56c208f8411c549528'
LK_HEAD = 0x40000
# offsets from the MBR in the stock scatter (physical_start_addr)
STOCK_PARTS = [('nvram', 0x400000, 0x500000), ('protect_f', 0x900000, 0xA00000),
               ('protect_s', 0x1300000, 0xA00000)]
UBOOT_OFF = 0x1D20000
EBR1_OFF = 0x80000                 # EBR1 right after the MBR, where install.bat writes it
MBR_LINEAR = 0x1400000             # the MBR can't sit later than this (user-area header >= 0)
MTK_MAGIC = b'\x88\x16\x88\x58'


class Dump:
    """Reads by mtkclient address from head.bin (optional) + q5-backup.bin."""
    def __init__(self, folder):
        self.main = open(os.path.join(folder, 'q5-backup.bin'), 'rb')
        hp = os.path.join(folder, 'head.bin')
        self.head = open(hp, 'rb') if os.path.exists(hp) else None
        self.lo = 0 if self.head else DUMP_START
        self.hi = DUMP_START + DUMP_LEN

    def close(self):
        self.main.close()
        if self.head:
            self.head.close()

    def has(self, addr, n):
        return self.lo <= addr and addr + n <= self.hi

    def read(self, addr, n):
        if not self.has(addr, n):
            return None
        out = b''
        if addr < DUMP_START:
            k = min(n, DUMP_START - addr)
            self.head.seek(addr)
            out = self.head.read(k)
            addr, n = addr + k, n - k
        if n:
            self.main.seek(addr - DUMP_START)
            out += self.main.read(n)
        return out


def entries(sec):
    """(type, start lba, sectors) of the used entries of an MBR/EBR sector, or None."""
    if not sec or len(sec) < SECTOR or sec[510:512] != b'\x55\xaa':
        return None
    out = []
    for i in range(4):
        e = sec[0x1BE + 16 * i:0x1BE + 16 * i + 16]
        start, size = struct.unpack('<II', e[8:16])
        if e[4]:
            out.append((e[4], start, size))
    return out


def find_table(d):
    """mtkclient address of the MBR, the MBR entries, EBR1 address and EBR1 entries."""
    # the two known places first, then every 128 KiB boundary (MediaTek partitions are aligned
    # to that) up to the end of the image scan; issue #1's player has it at 0xb80000
    for base in [DUMP_START, 0] + list(range(d.lo, 0x6800000, 0x20000)):
        mbr = entries(d.read(base, SECTOR))
        if not mbr:
            continue
        ext = [e for e in mbr if e[0] in (0x05, 0x0F)]
        if not ext or not any(e[0] == 0x83 for e in mbr):
            continue
        ebr_addr = base + ext[0][1] * SECTOR
        ebr = entries(d.read(ebr_addr, SECTOR))
        if ebr and any(e[0] == 0x83 for e in ebr):
            return base, mbr, ebr_addr, ebr
    return None


def mtk_header(blk):
    if blk and blk[:4] == MTK_MAGIC:
        return blk[8:40].split(b'\0')[0].decode('ascii', 'backslashreplace')
    return None


def scan_images(d, lo, hi):
    """MediaTek-headered and Android boot images on 128 KiB boundaries."""
    found = []
    for a in range(lo, hi, 0x20000):
        blk = d.read(a, 64)
        if not blk:
            continue
        name = mtk_header(blk)
        if name:
            found.append((a, 'MTK header "%s"' % name))
        elif blk[:8] == b'ANDROID!':
            found.append((a, 'Android boot image'))
    return found


def preloader_name(path):
    if not os.path.exists(path):
        return None
    with open(path, 'rb') as f:
        data = f.read()
    m = re.search(rb'preloader_([0-9A-Za-z_]+)', data) or re.search(rb'([0-9a-z_]{4,}_kk)\0', data)
    return m.group(1).decode() if m else None


def sha(data):
    return hashlib.sha256(data).hexdigest()


def main(folder, check_only=False):
    d = Dump(folder)
    try:
        return report(d, folder, check_only)
    finally:
        d.close()


def report(d, folder, check_only):
    rep = ['Bidhata-Q5 backup map (addresses are mtkclient addresses)', '']

    def read_file(name):
        p = os.path.join(folder, name)
        if not os.path.exists(p):
            return None
        with open(p, 'rb') as f:
            return f.read()

    def save(name, data, result=False):
        # --check leaves the backup's files alone, except ebr1.bin: restore-stock.bat checks its
        # restore against it, and a backup from an older script may lack it or hold a cut from
        # the wrong place. It is only a copy of what q5-backup.bin holds where the table is.
        if check_only and not result and not (name == 'ebr1.bin' and read_file(name) != data):
            return
        with open(os.path.join(folder, name), 'wb') as f:
            f.write(data)

    t = find_table(d)
    layout, lk_state = 'unknown', 'notfound'
    base_ok = False
    if not t:
        rep.append('Partition table: NOT FOUND' + ('' if d.head else
                   ' (old backup without head.bin: run the new backup.bat)'))
        base = None
    else:
        base, mbr, ebr_addr, ebr = t
        ebr_sec = d.read(ebr_addr, SECTOR)
        save('ebr1.bin', ebr_sec)
        e_hash = sha(ebr_sec)
        known = EBR1_KNOWN.get(e_hash)
        # the install and restore scripts write EBR1 right after the MBR and add the shift
        # (base - 0x800000) to every address; the backup starts at 0x800000, so base can't be lower
        base_ok = DUMP_START <= base <= MBR_LINEAR and base % 0x20000 == 0
        if known and base_ok and ebr_addr == base + EBR1_OFF:
            layout = known
        rep.append('MBR at %#x, EBR1 at %#x (sha256 %s, %s)' % (
            base, ebr_addr, e_hash, known or 'not a known table'))
        for i, (ty, st, n) in enumerate(mbr):
            size = 'to the end' if n >= 0x80000000 else '%d MiB' % (n * SECTOR >> 20)
            rep.append('  MBR  %d: type %02x at %#x, %s' % (i, ty, base + st * SECTOR, size))
        ebr_lba = (ebr_addr - base) // SECTOR
        for i, (ty, st, n) in enumerate(ebr):
            if ty in (0x05, 0x0F):
                rep.append('  EBR1 %d: type %02x, link to the next EBR' % (i, ty))
                continue
            size = 'to the end' if n >= 0x80000000 else '%d MiB' % (n * SECTOR >> 20)
            rep.append('  EBR1 %d: type %02x at %#x, %s' % (i, ty, base + (ebr_lba + st) * SECTOR, size))
        if layout != 'unknown' and base != DUMP_START:
            rep.append('  (everything sits %#x further along than on the players Bidhata was'
                       ' made on)' % (base - DUMP_START))
        # the scatter offsets of the calibration are only known for the tested tables
        if layout != 'unknown':
            for name, off, n in STOCK_PARTS:
                save(name + '.bin', d.read(base + off, n))

    # the bootloader: where the stock scatter puts it, else wherever an "LK" header is
    lk_addr = None
    starts = [base + UBOOT_OFF] if base is not None else []
    for a in starts + [x for x, _ in scan_images(d, d.lo, 0x6800000)]:
        if mtk_header(d.read(a, 64)) == 'LK':
            lk_addr = a
            break
    if lk_addr is not None:
        head = d.read(lk_addr, LK_HEAD)
        save('lk-head.bin', head)
        lk_state = 'stock' if sha(head) == LK_STOCK else 'other'
        where = ''
        if base is None or lk_addr != base + UBOOT_OFF:
            lk_state, where = 'misplaced', ', not where the partition table puts lk'
        rep.append('Bootloader (lk) at %#x, first 256 KiB sha256 %s (%s%s)' % (
            lk_addr, sha(head), 'stock' if sha(head) == LK_STOCK else 'other', where))
    else:
        rep.append('Bootloader (lk): NOT FOUND in the backup')

    rep.append('')
    rep.append('Images found below 0x6800000:')
    for a, what in scan_images(d, d.lo, 0x6800000):
        rep.append('  %#x  %s' % (a, what))
    rep.append('')
    rep.append('Preloader: %s' % (preloader_name(os.path.join(folder, 'preloader.bin')) or 'name not found'))
    rep.append('Head of eMMC (0..0x800000): %s' % (
        'not in this backup' if not d.head else
        'blank' if not any(d.read(0, HEAD_LEN)) else 'has data'))
    rep.append('')
    rep.append('Result: layout %s, bootloader %s' % (layout, lk_state))

    save('layout.txt', (layout + '\r\n').encode(), True)
    base_txt = os.path.join(folder, 'base.txt')
    if layout != 'unknown':
        save('base.txt', ('%#x\r\n' % base).encode(), True)
    elif os.path.exists(base_txt):
        os.remove(base_txt)
    save('bootloader.txt', (lk_state + '\r\n').encode(), True)
    save('partitions.txt', ('\r\n'.join(rep) + '\r\n').encode(), True)
    print('\n'.join(rep))
    if check_only:
        return 0
    sums = []
    for name in sorted(os.listdir(folder)):
        if name.endswith('.bin'):
            h = hashlib.sha256()
            with open(os.path.join(folder, name), 'rb') as f:
                for chunk in iter(lambda: f.read(8 << 20), b''):
                    h.update(chunk)
            sums.append('%s  %s' % (h.hexdigest(), name))
    save('SHA256SUMS.txt', ('\r\n'.join(sums) + '\r\n').encode())
    return 0


if __name__ == '__main__':
    args = sys.argv[1:]
    check = args[:1] == ['--check']
    if check:
        args = args[1:]
    if len(args) != 1:
        sys.exit('usage: q5layout.py [--check] <backup folder>')
    sys.exit(main(args[0], check))

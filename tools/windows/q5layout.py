#!/usr/bin/env python3
# Works out where things are in a backup made by backup.bat, instead of assuming the layout of
# the Q5s Bidhata was developed on. Run by backup.bat:  q5layout.py <backup folder>
# install.bat runs it with --check on older backups (no partitions.txt): that only writes the
# three .txt results and leaves the backup's files and SHA256SUMS.txt alone.
#
# On those players the partition table (MBR) sits at mtkclient address 0x800000 and the first
# 8 MiB of the eMMC are blank. Other Q5s (newer firmware, another eMMC chip) may have it at 0.
# install.bat and restore-stock.bat write at fixed addresses that are only right in the first
# case, so this script finds the MBR, follows it to EBR1, finds the bootloader (lk) by its
# MediaTek header, and writes:
#   layout.txt      stock | bidhata | unknown   (unknown: the scripts must not write)
#   bootloader.txt  stock | other | notfound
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
EBR1_ADDR = DUMP_START + 0x80000   # where install.bat writes it and restore-stock.bat checks it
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

    def save(name, data, result=False):
        if check_only and not result:
            return
        with open(os.path.join(folder, name), 'wb') as f:
            f.write(data)

    t = find_table(d)
    layout, lk_state = 'unknown', 'notfound'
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
        # the install and restore scripts write and check EBR1 at this one address
        if known and base == DUMP_START and ebr_addr == EBR1_ADDR:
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
        if lk_state == 'stock' and lk_addr != DUMP_START + UBOOT_OFF:
            lk_state, where = 'other', ', but not where install.bat expects it'
        rep.append('Bootloader (lk) at %#x, first 256 KiB sha256 %s (%s%s)' % (
            lk_addr, sha(head), lk_state, where))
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

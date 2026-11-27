#!/usr/bin/env python3
"""Turn Tesseract's per-page Bengali text (001.txt, 002.txt, ...) of a scanned book into an EPUB
that Cool Reader can show (page curl) and read aloud.

    ocr-to-epub.py <pages dir> <out.epub> <title> [first page of the story] [pages per section]

Only safe clean-ups: page numbers and printer's signatures go, wrapped lines become paragraphs,
"1" after a Bengali letter and "।" inside a word become া (Tesseract's usual misreads).
"""
import html, os, re, sys, unicodedata, uuid, zipfile

src, out, title = sys.argv[1], sys.argv[2], sys.argv[3]
first = int(sys.argv[4]) if len(sys.argv) > 4 else 1
per = int(sys.argv[5]) if len(sys.argv) > 5 else 10

BN = 'ঀ-৿'
BN_DIGITS = '০১২৩৪৫৬৭৮৯'

def clean_line(s):
    s = s.strip()
    s = re.sub(r'(?<=[' + BN + r'])1', 'া', s)                 # "সাদ1" -> "সাদা"
    s = re.sub(r'(?<=[' + BN + r'])[।৷](?=[' + BN + r'])', 'া', s)   # "স।দা" -> "সাদা"
    s = s.replace('৷', '।')                                     # Tesseract's look-alike dari
    s = re.sub(r'^[-_—–]{1,3}\s*', '—', s)                      # dialogue dash
    s = re.sub(r'[-_]{2,}', '—', s)
    s = s.replace('_', '')
    return unicodedata.normalize('NFC', s)

def is_noise(s):
    t = s.strip()
    if not t:
        return False
    if re.fullmatch(r'[\s' + BN_DIGITS + r'0-9.,:;\'"&*|()\[\]-]+', t):   # page numbers, specks
        return True
    if re.fullmatch(r'\S{2,12}\s*[-—_]{1,3}\s*[' + BN_DIGITS + r'0-9 ]{1,4}', t):   # "সোমনাথ--১"
        return True
    return len(t) <= 2 and not re.search('[' + BN + ']{2}', t)

def page_paragraphs(text):
    # a paragraph ends at a blank line, or at a line clearly shorter than a full line that ends a
    # sentence (Tesseract doesn't always leave blank lines between paragraphs)
    lines = [l for l in text.splitlines()]
    full = max([len(l.strip()) for l in lines if l.strip() and not is_noise(l)] or [1])
    paras, cur = [], []
    for raw in lines:
        if not raw.strip():
            if cur:
                paras.append(' '.join(cur)); cur = []
            continue
        if is_noise(raw):
            continue
        line = clean_line(raw)
        cur.append(line)
        if len(raw.strip()) < 0.75 * full and line.rstrip(' \'"”’').endswith(ENDS):
            paras.append(' '.join(cur)); cur = []
    if cur:
        paras.append(' '.join(cur))
    return [p for p in paras if p.strip()]

ENDS = ('।', '?', '!', '”', '"', "'", '॥', '.', '…')
pages = sorted(f for f in os.listdir(src) if re.fullmatch(r'\d{3}\.txt', f))
sections, cur, carry = [], [], None
for i, f in enumerate(pages, start=1):
    if i < first:
        continue
    paras = page_paragraphs(open(os.path.join(src, f), encoding='utf-8').read())
    if carry is not None and paras and not carry.endswith(ENDS):
        paras[0] = carry + ' ' + paras[0]          # a paragraph running over the page break
    elif carry is not None:
        cur.append(carry)
    carry = paras.pop() if paras else carry
    cur.extend(paras)
    if (i - first + 1) % per == 0:
        if carry is not None and carry.endswith(ENDS):
            cur.append(carry); carry = None
        sections.append((i, cur)); cur = []
if carry is not None:
    cur.append(carry)
if cur:
    sections.append((len(pages), cur))

def bn(n):
    return ''.join(BN_DIGITS[int(d)] for d in str(n))

book_id = 'urn:uuid:' + str(uuid.uuid5(uuid.NAMESPACE_URL, 'bidhata-ocr:' + title))
z = zipfile.ZipFile(out, 'w')
z.writestr('mimetype', 'application/epub+zip', compress_type=zipfile.ZIP_STORED)
z.writestr('META-INF/container.xml', '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>', compress_type=zipfile.ZIP_DEFLATED)
items, spine, nav = [], [], []
start = first
for n, (last, paras) in enumerate(sections, start=1):
    name = 'p%03d.xhtml' % n
    head = 'পৃষ্ঠা %s–%s' % (bn(start - first + 1), bn(last - first + 1))
    body = ''.join('<p>%s</p>\n' % html.escape(p) for p in paras)
    z.writestr('OEBPS/' + name, '<?xml version="1.0" encoding="utf-8"?>\n<html xmlns="http://www.w3.org/1999/xhtml" xml:lang="bn"><head><title>%s</title><style>p{text-indent:1.2em;margin:0 0 .4em 0}</style></head><body><h3>%s</h3>\n%s</body></html>' % (head, head, body), compress_type=zipfile.ZIP_DEFLATED)
    items.append('<item id="s%d" href="%s" media-type="application/xhtml+xml"/>' % (n, name))
    spine.append('<itemref idref="s%d"/>' % n)
    nav.append('<navPoint id="n%d" playOrder="%d"><navLabel><text>%s</text></navLabel><content src="%s"/></navPoint>' % (n, n, head, name))
    start = last + 1
z.writestr('OEBPS/toc.ncx', '<?xml version="1.0" encoding="utf-8"?><ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><head><meta name="dtb:uid" content="%s"/></head><docTitle><text>%s</text></docTitle><navMap>%s</navMap></ncx>' % (book_id, html.escape(title), ''.join(nav)), compress_type=zipfile.ZIP_DEFLATED)
z.writestr('OEBPS/content.opf', '<?xml version="1.0" encoding="utf-8"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>%s</dc:title><dc:language>bn</dc:language><dc:identifier id="id">%s</dc:identifier></metadata><manifest><item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>%s</manifest><spine toc="ncx">%s</spine></package>' % (html.escape(title), book_id, ''.join(items), ''.join(spine)), compress_type=zipfile.ZIP_DEFLATED)
z.close()
print('%d sections, %d paragraphs, %d characters' % (len(sections), sum(len(p) for _, p in sections), sum(len(x) for _, p in sections for x in p)))

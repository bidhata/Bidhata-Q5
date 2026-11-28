#!/usr/bin/env python3
"""Draw docs/banner.png from the wallpaper and three screenshots in docs/screens.

usage: tools/make-banner.py <fonts dir with NotoSerif-Regular.ttf, Roboto-Light/Regular.ttf>
The fonts are the ones Android ships (external/noto-fonts, external/roboto-fonts).
"""
import os
import sys

from PIL import Image, ImageDraw, ImageFilter, ImageFont

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FONTS = sys.argv[1] if len(sys.argv) > 1 else '.'
W, H = 1600, 820
AMBER = (240, 132, 30)
INK = (240, 236, 228)
DIM = (205, 198, 186)


def font(name, size):
    for root, _, files in os.walk(FONTS):
        if name in files:
            return ImageFont.truetype(os.path.join(root, name), size)
    sys.exit('font not found: ' + name)


def background():
    wp = Image.open(os.path.join(REPO, 'configs/bidhata_wallpaper.jpg')).convert('RGB')
    s = W / wp.width
    wp = wp.resize((W, int(wp.height * s)), Image.LANCZOS)
    top = int(wp.height * 0.30)          # the sun and the first ridges
    bg = wp.crop((0, top, W, top + H))
    # darken the left half so the text reads well (contrast over the hills)
    shade = Image.new('L', (W, H))
    d = ImageDraw.Draw(shade)
    for x in range(W):
        d.line([(x, 0), (x, H)], fill=int(170 * max(0.0, 1 - x / (W * 0.62))))
    return Image.composite(Image.new('RGB', (W, H), (10, 12, 14)), bg, shade)


def device(shot, width):
    """A screenshot in a simple rounded dark frame, with a soft shadow."""
    im = Image.open(os.path.join(REPO, 'docs/screens', shot)).convert('RGB')
    h = int(im.height * width / im.width)
    im = im.resize((width, h), Image.LANCZOS)
    pad, r = 12, 30
    fw, fh = width + 2 * pad, h + 2 * pad
    frame = Image.new('RGBA', (fw + 60, fh + 60), (0, 0, 0, 0))
    sh = Image.new('L', frame.size, 0)
    ImageDraw.Draw(sh).rounded_rectangle([30, 38, 30 + fw, 38 + fh], r, fill=170)
    frame.paste((0, 0, 0, 255), (0, 0), sh.filter(ImageFilter.GaussianBlur(16)))
    body = Image.new('RGBA', (fw, fh), (0, 0, 0, 0))
    ImageDraw.Draw(body).rounded_rectangle([0, 0, fw - 1, fh - 1], r, fill=(22, 22, 24, 255),
                                           outline=(70, 70, 74, 255), width=2)
    mask = Image.new('L', (width, h), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, width - 1, h - 1], r - 10, fill=255)
    body.paste(im, (pad, pad), mask)
    frame.alpha_composite(body, (30, 30))
    return frame


def main():
    img = background().convert('RGBA')
    d = ImageDraw.Draw(img)
    d.text((80, 92), 'Bidhata-Q5', font=font('NotoSerif-Regular.ttf', 112), fill=INK)
    d.text((86, 238), 'A budget DAP, finally done right.', font=font('Roboto-Light.ttf', 42), fill=INK)
    body = font('Roboto-Regular.ttf', 31)
    lines = [('Android 6.0.1  ·  LDAC · AAC · SBC XQ', AMBER),
             ('AutoEQ for every app  ·  Bidhata Player', DIM),
             ('Bengali, Hindi, English voices  ·  FM radio', DIM),
             ('Hardware video  ·  made for listening', DIM)]
    y = 318
    for text, col in lines:
        d.text((88, y), text, font=body, fill=col)
        y += 50
    tag = font('Roboto-Regular.ttf', 24)
    d.rounded_rectangle([88, y + 22, 88 + 118, y + 62], 20, outline=AMBER, width=2)
    d.text((107, y + 27), 'v0.5.0', font=tag, fill=AMBER)

    shots = [('02_home_playing.png', 290, 690, 205), ('04_lock_playing.png', 300, 960, 140),
             ('05_now_playing.png', 290, 1240, 205)]
    for name, width, x, y0 in shots:
        f = device(name, width)
        img.alpha_composite(f, (x - 30, y0 - 30))
    out = os.path.join(REPO, 'docs/banner.png')
    img.convert('RGB').save(out, optimize=True)
    print(out)


if __name__ == '__main__':
    main()

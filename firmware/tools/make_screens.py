"""Vẽ các màn hình trạng thái có dấu tiếng Việt thành JPEG nhúng trong firmware."""
import io, pathlib, sys
from PIL import Image, ImageDraw, ImageFont
B = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"; R = B.replace("-Bold", "")
def screen(title, lines, color):
    im = Image.new("RGB", (240, 240), "black"); d = ImageDraw.Draw(im)
    d.ellipse((3, 3, 236, 236), outline=color, width=4)
    # Vùng y 48..148 để trống cho đồng hồ do firmware vẽ.
    d.text((120, 168), title, font=ImageFont.truetype(B, 19), fill="white", anchor="mm")
    for i, l in enumerate(lines):
        d.text((120, 191 + 17 * i), l, font=ImageFont.truetype(R, 13), fill="#b8c0cc", anchor="mm")
    b = io.BytesIO(); im.save(b, "JPEG", quality=88, subsampling=0); return b.getvalue(), im
out = "#pragma once\n// Sinh bởi tools/make_screens.py\n#include <stdint.h>\n"
ims = []
for n, a in {"wait": ("ESP HUD", ["Mở app ESP HUD"], "#4285f4"),
             "lost": ("Mất kết nối", ["Chờ điện thoại…"], "#ea4335")}.items():
    j, im = screen(*a); ims.append(im)
    out += f"static const uint8_t screen_{n}[] = {{{','.join(map(str, j))}}};\n"
pathlib.Path(__file__).parent.parent.joinpath("src/screens.h").write_text(out)
if len(sys.argv) > 1:
    s = Image.new("RGB", (480, 240)); [s.paste(i, (240 * k, 0)) for k, i in enumerate(ims)]; s.save(sys.argv[1])

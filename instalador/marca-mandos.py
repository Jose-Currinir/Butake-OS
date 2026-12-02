"""Banner de Android TV para Mandos Butake (640x360): placa blanca con el mando y el nombre, como los banners oficiales."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

W, H = 640, 360
img = Image.new("RGB", (W, H))
d = ImageDraw.Draw(img)
for y in range(H):
    for x in range(W):
        t = x / W * 0.6 + y / H * 0.4
        c = int(46 - 24 * t)
        img.putpixel((x, y), (c, c + 2, c + 6))
d.rounded_rectangle((56, 90, 236, 270), radius=42, fill=(255, 255, 255))
cx, cy = 146, 180
d.rounded_rectangle((cx - 30, cy - 62, cx + 30, cy + 62), radius=22, outline=(17, 17, 17), width=8)
d.ellipse((cx - 13, cy - 40, cx + 13, cy - 14), outline=(17, 17, 17), width=7)
d.line((cx - 14, cy + 30, cx + 14, cy + 30), fill=(17, 17, 17), width=8)
bold = ImageFont.truetype("/System/Library/Fonts/Supplemental/Arial Bold.ttf", 72)
regular = ImageFont.truetype("/System/Library/Fonts/Supplemental/Arial.ttf", 32)
d.text((276, 128), "Mandos", font=bold, fill=(255, 255, 255))
d.text((280, 214), "iPhone · Android", font=regular, fill=(190, 194, 200))
out = Path(__file__).resolve().parent / "mandos" / "res" / "drawable-nodpi" / "banner.png"
img.save(out, optimize=True)
print(out, img.size)

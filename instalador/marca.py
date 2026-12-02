from io import BytesIO
from pathlib import Path
from zipfile import ZIP_STORED, ZipFile
from PIL import Image, ImageDraw, ImageFont

assets = Path(__file__).resolve().parent
target = assets.parent / ".build" / "theme"
target.mkdir(parents=True, exist_ok=True)
font_path = Path("/System/Library/Fonts/Supplemental/Arial Bold.ttf")
font = ImageFont.truetype(str(font_path), 35)
logo = Image.open(assets / "logo.png").convert("RGBA")
logo.thumbnail((72, 72), Image.Resampling.LANCZOS)

brand = Image.new("RGBA", (1024, 132))
draw = ImageDraw.Draw(brand)
brand.alpha_composite(logo, ((1024 - logo.width) // 2, 0))
draw.text((512, 103), "Butake OS", fill="#171917", font=font, anchor="mm")
brand.save(target / "marca.png")

for part in ("w", "c", "e"):
    Image.new("RGB", (10, 48), "#daf2e4").save(target / f"seleccion_{part}.png")

splash_logo = Image.open(assets / "logo.png").convert("RGBA")
splash_logo.thumbnail((86, 86), Image.Resampling.LANCZOS)
with ZipFile(target / "bootanimation.zip", "w", ZIP_STORED) as animation:
    animation.writestr("desc.txt", "960 540 3\nc 0 0 part0\n")
    for frame in range(3):
        splash = Image.new("RGB", (960, 540), "#f4f4f0")
        splash.paste(splash_logo, ((960 - splash_logo.width) // 2, 178), splash_logo)
        draw = ImageDraw.Draw(splash)
        draw.text((480, 301), "Butake OS", fill="#171917", font=font, anchor="mm")
        for dot in range(3):
            x = 480 + (dot - 1) * 18
            draw.ellipse((x - 3, 345, x + 3, 351), fill="#0b8147" if dot == frame else "#aebbb2")
        png = BytesIO()
        splash.save(png, format="PNG")
        animation.writestr(f"part0/{frame:04}.png", png.getvalue())

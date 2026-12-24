from PIL import Image, ImageDraw, ImageFont
S = 512
img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
d = ImageDraw.Draw(img)
# 圆角深色底
r = 112
d.rounded_rectangle((8, 8, S - 8, S - 8), radius=r, fill=(15, 17, 21, 255), outline=(42, 49, 64, 255), width=8)
# 盾形轮廓
cx, top, bottom = S / 2, 96, 416
shield = [
    (cx - 150, top + 40), (cx - 60, top + 8), (cx, top), (cx + 60, top + 8), (cx + 150, top + 40),
    (cx + 150, top + 200), (cx + 120, top + 300), (cx, bottom), (cx - 120, top + 300), (cx - 150, top + 200),
]
d.polygon(shield, fill=(28, 33, 43, 255), outline=(74, 222, 128, 255))
d.line(shield + [shield[0]], fill=(74, 222, 128, 255), width=14, joint="curve")
# 中心"盾"字
font = None
for path in (r"C:\Windows\Fonts\msyhbd.ttc", r"C:\Windows\Fonts\msyh.ttc", r"C:\Windows\Fonts\simhei.ttf"):
    try:
        font = ImageFont.truetype(path, 170); break
    except Exception:
        pass
if font:
    txt = "灰"
    bbox = d.textbbox((0, 0), txt, font=font)
    w, h = bbox[2] - bbox[0], bbox[3] - bbox[1]
    d.text((cx - w / 2 - bbox[0], 232 - h / 2 - bbox[1]), txt, font=font, fill=(230, 233, 239, 255))
img.save("build/icon.ico", sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])
img.resize((256, 256), Image.LANCZOS).save("build/icon.png")
print("icon ok")

#!/usr/bin/env python3
"""產生幣種圖示（app/src/main/res/drawable-nodpi/coin_*.webp）。需要 Pillow。

圖案來自 npm 的 cryptocurrency-icons 0.18.1（CC0 1.0，公眾領域）：
  npm pack cryptocurrency-icons@0.18.1 && tar xzf cryptocurrency-icons-0.18.1.tgz
  python3 tools/icons/make_icons.py package/128/color

只收逐一看過的幣：代號會被別的幣重複使用，整包放進來可能配錯圖。其他幣用第一個字母。
"""
import pathlib
import shutil
import string
import sys

from PIL import Image, ImageDraw, ImageFont

COINS = ("btc eth sol bnb xrp doge avax ada trx link dot ltc bch xlm atom etc fil algo vet neo xtz uni aave comp "
         "zec dash icp snx crv yfi sushi grt bat zrx enj mana sand chz qtum theta ont zil").split()
OUT = pathlib.Path(__file__).resolve().parents[2] / "app/src/main/res/drawable-nodpi"
SIZE = 128


def save(image, name):
    image.save(OUT / f"coin_{name}.webp", lossless=True, quality=100)


def badge(letter):
    big = SIZE * 4
    image = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    draw = ImageDraw.Draw(image)
    draw.ellipse((0, 0, big - 1, big - 1), fill="#5B6B8C")
    font = ImageFont.load_default(size=big * 0.58)
    draw.text((big / 2, big / 2), letter, font=font, fill="white", anchor="mm", stroke_width=6, stroke_fill="white")
    return image.resize((SIZE, SIZE), Image.LANCZOS)


def main():
    source = pathlib.Path(sys.argv[1])
    shutil.rmtree(OUT, ignore_errors=True)
    OUT.mkdir(parents=True)
    for coin in COINS:
        save(Image.open(source / f"{coin}.png").convert("RGBA"), coin)
    for letter in string.ascii_uppercase + string.digits:
        save(badge(letter), f"letter_{letter.lower()}")
    save(badge("•"), "letter_other")


main()

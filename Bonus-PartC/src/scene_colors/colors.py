# Bonus-PartC
import colorsys
from io import BytesIO

import numpy as np
from PIL import Image


def color_name(red, green, blue):
    hue, saturation, value = colorsys.rgb_to_hsv(red / 255, green / 255, blue / 255)
    if value < 0.14:
        return "black"
    if saturation < 0.12:
        return "white" if value > 0.88 else "gray"
    angle = hue * 360
    if 15 <= angle < 50 and value < 0.65:
        return "brown"
    if angle < 15 or angle >= 345:
        return "pink" if saturation < 0.5 and value > 0.65 else "red"
    for boundary, name in [(45, "orange"), (70, "yellow"), (165, "green"),
                           (200, "cyan"), (260, "blue"), (290, "purple"), (345, "magenta")]:
        if angle < boundary:
            return name
    return "red"


def decode_frame(payload):
    if not isinstance(payload, bytes):
        raise ValueError("Expected a binary JPEG frame")
    offset = payload.find(b"\xff\xd8\xff", 0, 256)
    if offset < 0:
        raise ValueError("Binary message does not contain a JPEG header in its first 256 bytes")
    with Image.open(BytesIO(payload[offset:])) as image:
        image.load()
        return image.convert("RGB")


def extract_colors(image, bits=4, max_width=None):
    if not 1 <= bits <= 8:
        raise ValueError("bits must be between 1 and 8")
    image = image.convert("RGB")
    original_size = list(image.size)
    if max_width and image.width > max_width:
        height = max(1, round(image.height * max_width / image.width))
        image = image.resize((max_width, height), Image.Resampling.NEAREST)
    pixels = np.asarray(image, dtype=np.uint8).reshape(-1, 3)
    if not len(pixels):
        raise ValueError("Image has no pixels")
    grouped = pixels.astype(np.uint32) >> (8 - bits)
    keys = (grouped[:, 0] << (2 * bits)) | (grouped[:, 1] << bits) | grouped[:, 2]
    unique, inverse, counts = np.unique(keys, return_inverse=True, return_counts=True)
    means = np.stack([np.bincount(inverse, weights=pixels[:, channel], minlength=len(unique))
                      / counts for channel in range(3)], axis=1)
    order = np.argsort(-counts, kind="stable")
    colors = []
    names = {}
    for index in order:
        rgb = [int(value) for value in np.rint(means[index])]
        name = color_name(*rgb)
        count = int(counts[index])
        names[name] = names.get(name, 0) + count
        colors.append({"hex": "#{:02X}{:02X}{:02X}".format(*rgb), "rgb": rgb,
                       "name": name, "pixels": count, "percent": 100 * count / len(pixels)})
    return {"original_size": original_size, "analyzed_size": list(image.size),
            "bits_per_channel": bits, "pixel_count": len(pixels), "color_count": len(colors),
            "families": [{"name": name, "pixels": count, "percent": 100 * count / len(pixels)}
                         for name, count in sorted(names.items(), key=lambda item: -item[1])],
            "colors": colors}

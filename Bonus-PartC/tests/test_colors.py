# Bonus-PartC
from io import BytesIO
import unittest

from PIL import Image

from scene_colors.colors import color_name, decode_frame, extract_colors


class ColorTests(unittest.TestCase):
    def test_exact_rgb_counts_cover_entire_image(self):
        image = Image.new("RGB", (4, 1))
        image.putdata([(255, 0, 0), (255, 0, 0), (0, 255, 0), (0, 0, 255)])
        result = extract_colors(image, bits=8)
        self.assertEqual(result["color_count"], 3)
        self.assertEqual(result["colors"][0]["hex"], "#FF0000")
        self.assertEqual(result["colors"][0]["percent"], 50)
        self.assertEqual(sum(item["pixels"] for item in result["colors"]), 4)
        self.assertAlmostEqual(sum(item["percent"] for item in result["families"]), 100)

    def test_group_representative_is_actual_pixel_mean(self):
        image = Image.new("RGB", (2, 1))
        image.putdata([(16, 32, 48), (30, 46, 62)])
        result = extract_colors(image, bits=4)
        self.assertEqual(result["color_count"], 1)
        self.assertEqual(result["colors"][0]["rgb"], [23, 39, 55])

    def test_jpeg_with_legacy_prefix(self):
        output = BytesIO()
        Image.new("RGB", (8, 8), (255, 0, 0)).save(output, "JPEG")
        self.assertEqual(decode_frame(b"timestamp123" + output.getvalue()).size, (8, 8))

    def test_rejects_non_images(self):
        for payload in (b"not jpeg", b"\xff\xd8\xffbad jpeg", "text"):
            with self.assertRaises((ValueError, OSError)):
                decode_frame(payload)

    def test_sampling_is_explicit_and_keeps_aspect(self):
        image = Image.new("RGB", (100, 50), "white")
        result = extract_colors(image, max_width=20)
        self.assertEqual(result["original_size"], [100, 50])
        self.assertEqual(result["analyzed_size"], [20, 10])
        self.assertEqual(result["pixel_count"], 200)

    def test_names_and_grayscale(self):
        for rgb, name in [((0, 0, 0), "black"), ((255, 255, 255), "white"),
                          ((128, 128, 128), "gray"), ((255, 0, 0), "red"),
                          ((0, 255, 0), "green"), ((0, 0, 255), "blue")]:
            self.assertEqual(color_name(*rgb), name)


if __name__ == "__main__":
    unittest.main()

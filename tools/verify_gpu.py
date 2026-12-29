"""Run python tools/verify_gpu.py [adapter index] with numpy and wgpu 0.33."""
import sys
from pathlib import Path
from unittest.mock import patch

import numpy as np
import wgpu
from wgpu.utils.compute import compute_with_buffers

ROOT = Path(__file__).resolve().parents[1] / "app/src/main/assets/shaders"
W, H = 66, 19  # Partial groups on both axes.


def source(names):
    return "\n".join((ROOT / (name + ".wgsl")).read_text("utf8") for name in names.split())


def check(pattern, radius):
    p = np.zeros(44, np.float32)
    p[[9, 10, 11, 12, 13, 16, 17, 18, 22, 26, 28, 40, 41, 42, 43]] = 1
    p[:4] = W, H, 0, pattern
    p[8], p[33], p[35], p[37], p[38] = 1000, 1e-5, np.log2(.18), radius, H
    y, x = np.indices((H + 20, W))
    raw = np.where((x >= 32) & (x % 2 + 2 * (y % 2) == pattern), 350, 180).astype(np.uint16)
    tiled = source("develop tone grade spatial tiled")
    portable = source("develop tone grade portable")

    def dispatch(data, entry, cols, rows, words=1):
        # The desktop helper requires an entry point named main.
        shader = tiled if entry == "main" else portable.replace("fn " + entry + "(", "fn main(")
        size = 16 if entry == "main" else 8
        nx, ny = (W, H) if entry == "main" else (cols, rows)
        groups = ((nx + size - 1) // size, (ny + size - 1) // size, 1)
        return compute_with_buffers({0: data, 1: p}, {2: cols * rows * words * 4}, shader, n=groups)[2]

    p[39] = 1
    anchors = [(W + 15) // 16, (H + 15) // 16]
    a, b = [np.frombuffer(dispatch(raw, entry, *anchors), np.float32) for entry in ("main", "calibrate")]
    np.testing.assert_allclose(a, b, atol=1e-6, rtol=0)
    np.testing.assert_allclose(a[0], .18, atol=1e-6)
    p[39] = 0
    rgb = dispatch(raw, "calibrate", W, H + 16, 4)
    filtered = dispatch(rgb, "filterBand", W + 8, H + 8, 6)
    images = [dispatch(raw, "main", W, H), dispatch(filtered, "finishBand", W, H)]
    tiled_rgb, portable_rgb = [np.frombuffer(im, np.uint8).reshape(H, W, 4)[:, :, 2::-1] for im in images]
    for image in (tiled_rgb, portable_rgb):
        np.testing.assert_allclose(image[:, :26], 118, atol=1)
        assert (image[:, 34:, 0] > image[:, 34:, 1:].max(2)).all()
    np.testing.assert_allclose(tiled_rgb.astype(int), portable_rgb.astype(int), atol=1, rtol=0)


if __name__ == "__main__":
    adapter = wgpu.gpu.enumerate_adapters_sync()[int(sys.argv[1]) if len(sys.argv) > 1 else 0]
    print(adapter.info["device"], adapter.info["backend_type"])
    with patch("wgpu.utils.get_default_device", return_value=adapter.request_device_sync()):
        for radius in (2, 3, 4):
            for pattern in range(4):
                check(pattern, radius)
    print("12 anchor and render comparisons passed")

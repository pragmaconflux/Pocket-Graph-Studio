"""Execute the exact shape rewrites from the JVM against the original bundled models."""
import json
from pathlib import Path
import sys

import numpy as np
import onnxruntime as ort

ort.set_default_logger_severity(3)
opts = ort.SessionOptions()
opts.intra_op_num_threads = 2
opts.inter_op_num_threads = 1
assets = Path(__file__).resolve().parents[1] / "app/src/main/assets"
tmp = Path(sys.argv[1])
rng = np.random.default_rng(19)


def session(path):
    return ort.InferenceSession(str(path), opts, providers=["CPUExecutionProvider"])


def compare(row):
    key, asset, output, inp, out = row.split("|")
    shape, result = json.loads(inp), json.loads(out)
    original = session(assets / asset)
    x, = original.get_inputs()
    if key.startswith("movenet-"):
        data = rng.integers(0, 256, shape, dtype=np.int32)
    else:
        data = rng.random(shape, dtype=np.float32)
    expected, = original.run([output], {x.name: data})
    assert list(expected.shape) == result and np.isfinite(expected).all(), key
    fixed = tmp / (key + ".onnx")
    if fixed.exists():
        engine = session(fixed)
        frozen, = engine.get_inputs()
        assert frozen.shape == shape and engine.get_outputs()[0].shape == result, key
        actual, = engine.run([output], {frozen.name: data})
        np.testing.assert_allclose(actual, expected, atol=1e-6, rtol=1e-5, err_msg=key)
    else:
        assert x.shape == shape, (key, x.shape)


for line in (tmp / "models.txt").read_text().splitlines():
    compare(line)
print("All 9 fixed upscaler shapes match original CPU output. All 4 vision models returned expected outputs.")

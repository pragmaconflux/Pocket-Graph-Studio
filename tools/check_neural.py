"""Run with Python, NumPy and ONNX Runtime. No network or Android device required."""
from pathlib import Path
import numpy as np
import onnxruntime as ort

root = Path(__file__).resolve().parents[1] / "app/src/main/assets/studio54"
ort.set_default_logger_severity(3)
def model(name):
    return ort.InferenceSession(str(root / (name + ".onnx")), providers=["CPUExecutionProvider"])

sr = model("sr")
ramp = np.linspace(0, 1, 224 * 224, dtype=np.float32).reshape(1, 1, 224, 224)
result = sr.run(None, {"input": ramp})[0]
assert result.shape == (1, 1, 672, 672) and np.isfinite(result).all() and result.std() > 0.1
# Same pinned buffers reused across consecutive, different tiles as in StudioNeural.
bound = sr.io_binding()
data = np.empty_like(ramp)
output = np.empty_like(result)
bound.bind_input("input", "cpu", 0, np.float32, data.shape, data.ctypes.data)
bound.bind_output("output", "cpu", 0, np.float32, output.shape, output.ctypes.data)
for source in [ramp, 1 - ramp, ramp]:
    np.copyto(data, source)
    sr.run_with_iobinding(bound)
    np.testing.assert_array_equal(output, sr.run(None, {"input": data})[0])
print("PASS 224 to 672 neural reconstruction with repeated buffer reuse")

mini = model("mini")
vocab = (root / "vocab.txt").read_text(encoding="utf8").splitlines()
ideas = (root / "phrases.txt").read_text(encoding="utf8").splitlines()
vectors = np.fromfile(root / "vectors.bin", dtype=">f4").reshape(len(ideas), 384)
assert np.allclose(np.linalg.norm(vectors, axis=1), 1, atol=1e-5)
for words in ("cat dog fox pet animal", "blue night city", "a car on a road"):
    ids = np.array([[101] + [vocab.index(w) for w in words.split()] + [102]], dtype=np.int64)
    y = mini.run(None, {"input_ids":ids, "attention_mask":np.ones_like(ids), "token_type_ids":np.zeros_like(ids)})[0]
    assert y.shape == (1, ids.size, 384) and np.isfinite(y).all()
    best = ideas[np.argmax(vectors @ y[0].sum(0))]
    if "fox" in words:
        assert "fur" in best
    print(words, best)

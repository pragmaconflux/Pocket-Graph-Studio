"""Compare the final eight-channel H3 decoder stage with a float64 implementation.

The inputs are synthetic. The half-input path models just input rounding. It
does not reproduce the phone backend. No model tensors are written to disk.
Requires NumPy and the host library built from h3_audio_stage_check.cpp.
"""
import argparse
import ctypes as ct
import json
from pathlib import Path
import struct

import numpy as np


def load_stage(path):
    result = {}
    with path.open("rb") as f:
        length, = struct.unpack("<Q", f.read(8))
        if not 0 < length <= 8 * 1024 * 1024:
            raise ValueError("Invalid tensor header length")
        header = json.loads(f.read(length))

        def load(key, shape):
            entry = header[key]
            begin, end = entry["data_offsets"]
            if (entry["dtype"] != "F32" or entry["shape"] != list(shape)
                    or begin < 0 or end - begin != 4 * np.prod(shape)):
                raise ValueError(f"Unexpected tensor layout for {key}")
            f.seek(8 + length + begin)
            values = np.frombuffer(f.read(end - begin), "<f4").reshape(shape)
            if not np.isfinite(values).all():
                raise ValueError(f"Invalid parameters in {key}")
            result[key] = values

        def activation(prefix):
            load(prefix + ".act.alpha", (8,))
            load(prefix + ".act.beta", (8,))
            load(prefix + ".upsample.filter", (1, 1, 12))
            load(prefix + ".downsample.lowpass.filter", (1, 1, 12))

        for i, kernel in enumerate((3, 7, 11), 18):
            block = f"decoder.resblocks.{i}"
            for j in range(6):
                activation(f"{block}.activations.{j}")
                name = f"{block}.convs{1+j%2}.{j//2}"
                load(name + ".weight", (8, 8, kernel))
                load(name + ".bias", (8,))
        activation("decoder.activation_post")
        load("decoder.conv_post.weight", (1, 8, 7))
    return result


def bind(path):
    lib = ct.CDLL(str(path.resolve(strict=True)))
    ptr = np.ctypeslib.ndpointer(np.float32, flags="C_CONTIGUOUS, ALIGNED")
    lib.pg_stage_convolve.argtypes = [ptr] * 3 + [ct.c_int] * 4
    lib.pg_stage_convolve.restype = ct.c_int
    lib.pg_stage_activate.argtypes = [ptr] * 6 + [ct.c_int]
    lib.pg_stage_activate.restype = None
    return lib


def reference_activation(x, up, down, alpha, denominator):
    # Extend before interpolation. Insert zeros then convolve each stream,
    # independent of the C++ kernel's phase indexing and worker boundaries.
    n = x.shape[1]
    z = np.zeros((8, 2 * (n + 6)), dtype=np.float64)
    z[:, ::2] = np.pad(x, ((0, 0), (3, 3)), mode="edge")
    high = np.stack([np.convolve(row, up) for row in z])[:, 11:11+2*n] * 2
    high += np.sin(high * alpha[:, None])**2 / denominator[:, None]
    padded = np.pad(high, ((0, 0), (5, 6)), mode="edge")
    return np.stack([np.correlate(row, down, "valid")[::2] for row in padded])


def reference_conv(x, w, dilation):
    pad = dilation * (w.shape[2] - 1) // 2
    windows = np.lib.stride_tricks.sliding_window_view(
        np.pad(x, ((0, 0), (pad, pad))), 2 * pad + 1, axis=1)
    return np.einsum("ctk,ock->ot", windows[:, :, ::dilation], w, dtype=np.float64)


def decode(features, tensors, lib=None, round_inputs=False):
    dtype = np.float32 if lib is not None else np.float64
    n = features.shape[1]

    def activate(x, key):
        up = tensors[key + ".upsample.filter"].ravel().astype(dtype)
        down = tensors[key + ".downsample.lowpass.filter"].ravel().astype(dtype)
        alpha = np.exp(tensors[key + ".act.alpha"].astype(dtype))
        denominator = np.exp(tensors[key + ".act.beta"].astype(dtype)) + dtype(1e-9)
        if lib is None:
            return reference_activation(x, up, down, alpha, denominator)
        y = np.empty_like(x)
        lib.pg_stage_activate(y, x, up, down, alpha, denominator, n)
        return y

    def conv(x, key, dilation):
        w = tensors[key + ".weight"]
        if lib is None:
            y = reference_conv(x, w, dilation)
        else:
            if round_inputs:
                x = x.astype(np.float16).astype(np.float32)
            y = np.empty((w.shape[0], n), dtype=dtype)
            if not lib.pg_stage_convolve(y, x, w, n, w.shape[0], w.shape[2], dilation):
                raise ValueError(f"Host kernel rejected {key}")
        if key + ".bias" in tensors:
            y += tensors[key + ".bias"][:, None]
        return y

    total = np.zeros_like(features, dtype=dtype)
    for i in (18, 19, 20):
        name = f"decoder.resblocks.{i}"
        h = features.astype(dtype)
        for j, d in enumerate((1, 3, 5)):
            v = activate(h, f"{name}.activations.{2*j}")
            v = conv(v, f"{name}.convs1.{j}", d)
            v = activate(v, f"{name}.activations.{2*j+1}")
            h += conv(v, f"{name}.convs2.{j}", 1)
        total += h
    output = activate(total * dtype(1/3), "decoder.activation_post")
    return conv(output, "decoder.conv_post", 1)


def check(tensors, lib):
    rng = np.random.default_rng(916)
    edge = np.zeros((8, 1025), dtype=np.float32)
    edge[:, [0, 127, 512, -1]] = rng.standard_normal((8, 4)) * .05
    smooth = np.cumsum(rng.normal(0, .001, (8, 4097)), axis=1).astype(np.float32)
    noise = rng.normal(0, .05, (8, 4097)).astype(np.float32)
    cases = []
    for case, x in (("impulses", edge), ("smooth", smooth), ("noise", noise)):
        truth = decode(x, tensors)
        trial = decode(x, tensors, lib)
        rounded = decode(x, tensors, lib, round_inputs=True)

        def error(a, b):
            return float(np.sqrt(np.mean((a.astype(np.float64) - b)**2)))

        row = dict(signal=case, samples=x.shape[1], before_clamp_rmse=error(trial, truth),
                   half_input_rmse=error(rounded, truth),
                   peak_error=float(np.max(np.abs(trial - truth))),
                   clipped_reference_samples=int(np.sum(np.abs(truth) > 1)),
                   after_clamp_rmse=error(trial.clip(-1, 1), truth.clip(-1, 1)))
        if not (row["before_clamp_rmse"] < row["half_input_rmse"]
                and row["peak_error"] < 1e-4):
            raise AssertionError(row)
        cases.append(row)
    return dict(reference="float64", synthetic=True, tensors=len(tensors), cases=cases)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("weights", type=Path)
    parser.add_argument("library", type=Path)
    args = parser.parse_args()
    print(json.dumps(check(load_stage(args.weights), bind(args.library)), indent=2, allow_nan=False))

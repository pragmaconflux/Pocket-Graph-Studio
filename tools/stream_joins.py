"""Measure levels at actual H3 frame joins in a decoded PCM16 WAV.

These are signal diagnostics. Natural pauses and speech onsets can also cause
large differences. Listen before drawing conclusions about words or identity.
"""
from array import array
import argparse
import json
from math import log10
import sys
import wave


def db(value):
    return round(20*log10(max(1e-6, value)), 2)


def measure(samples, rate, channels, joins, fps):
    if rate < 1000 or channels not in (1, 2) or fps < 1 or len(samples) % channels:
        raise ValueError("Expected mono or stereo PCM and a positive frame rate")
    n = len(samples) // channels
    edges = [(frame * rate + fps//2)//fps for frame in joins]
    bounds = [0, *edges, n]
    if any(a >= b for a, b in zip(bounds, bounds[1:])):
        raise ValueError("Join frames must be ordered and inside the clip")

    def level(start, end):
        part = samples[start * channels:end * channels]
        return db((sum(s*s for s in part)/len(part))**0.5 / 32768)

    rows = []
    for i, cut in enumerate(edges, 1):
        width = min(rate * 160//1000, cut - bounds[i-1], bounds[i+1] - cut)
        left = level(cut - width, cut)
        right = level(cut, cut + width)
        delta = max(abs(samples[cut*channels+c] - samples[(cut-1)*channels+c]) for c in range(channels))
        rows.append(dict(frame=joins[i-1], time_s=round(cut/rate, 6),
                         before_dbfs=left, after_dbfs=right, change_db=round(right-left, 2),
                         sample_jump_dbfs=db(delta/32768)))
    return dict(samples_per_channel=n, duration_s=n/rate, joins=rows)


def read(path, joins, fps=24):
    with wave.open(str(path), 'rb') as f:
        if f.getsampwidth() != 2:
            raise ValueError("Decode to 16-bit PCM first")
        samples = array('h', f.readframes(f.getnframes()))
        if len(samples) != f.getnframes()*f.getnchannels():
            raise ValueError("Truncated audio")
        if sys.byteorder != "little":
            samples.byteswap()
        return measure(samples, f.getframerate(), f.getnchannels(), joins, fps)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("wav")
    parser.add_argument("--frames", nargs="+", type=int, default=[56, 111, 166, 221])
    parser.add_argument("--fps", type=int, default=24)
    args = parser.parse_args()
    print(json.dumps(read(args.wav, args.frames, args.fps), indent=2))

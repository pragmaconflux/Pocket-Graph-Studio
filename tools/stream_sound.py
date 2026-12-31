"""Flag timing and level changes worth listening to in 32 kHz Studio PCM exports.

Input is a 16-bit stereo WAV decoded from the complete MP4, with no gain,
silence removal or resampling. All events are review points. A natural pause
or environmental sound can trigger them too. This does not assess dialogue.
"""
import argparse
from array import array
import json
import math
from pathlib import Path
import sys
import wave

RATE = 32000
HOP = RATE // 100
QUIET = -65.0
ACTIVE = -40.0


def db(mean_square):
    return 10 * math.log10(max(1e-12, mean_square / (32768 ** 2)))


def analyze(pcm):
    """PCM is interleaved L,R. Preserve both channels for energy estimates."""
    if len(pcm) < 40 * HOP or len(pcm) % (2 * HOP):
        raise ValueError("Need at least 200 ms and an integral number of 10 ms windows")
    levels = []
    silence = []
    for start in range(0, len(pcm), 2 * HOP):
        buf = pcm[start:start+2*HOP]
        total = sum(x*x for x in buf)
        levels.append(db(total / (2*HOP)))
        silence.append(total == 0)

    # Both sides must contain sound within 20 ms of the gap. The -65/-40
    # gates impose a minimum 25 dB change on each side.
    gaps = []
    i = 0
    while i < len(levels):
        if levels[i] > QUIET:
            i += 1
            continue
        start = i
        while i < len(levels) and levels[i] <= QUIET:
            i += 1
        if start and i < len(levels) and i - start <= 8:
            left = max(levels[max(0,start-2):start])
            right = max(levels[i:i+2])
            if min(left, right) >= ACTIVE:
                gaps.append(dict(start_ms=start*10, duration_ms=(i-start)*10,
                                 digital_silence_ms=10*sum(silence[start:i]),
                                 before_dbfs=round(left,2), after_dbfs=round(right,2)))
    active = [i for i,v in enumerate(levels) if v >= ACTIVE]
    return dict(duration_ms=len(levels)*10, first_10ms_dbfs=round(levels[0],2),
                last_10ms_dbfs=round(levels[-1],2),
                first_active_ms=10*active[0] if active else None,
                end_active_ms=10*(active[-1]+1) if active else None,
                active_start=levels[0] >= ACTIVE, active_end=levels[-1] >= ACTIVE,
                short_gaps=gaps)


def read(path):
    with wave.open(str(path),"rb") as wav:
        if (wav.getnchannels(), wav.getsampwidth(), wav.getframerate(), wav.getcomptype()) != (2, 2, RATE, "NONE"):
            raise ValueError("Expected 32 kHz PCM16 stereo")
        buf = wav.readframes(wav.getnframes())
        if len(buf) != 4*wav.getnframes():
            raise ValueError("Incomplete soundtrack")
    pcm = array("h")
    pcm.frombytes(buf)
    if sys.byteorder != "little":
        pcm.byteswap()
    return analyze(pcm)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("wav", type=Path, nargs="+")
    args = parser.parse_args()
    print(json.dumps([dict(file=p.name, **read(p)) for p in args.wav], indent=2))

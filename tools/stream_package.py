"""Offline checks for the external-weight Studio build."""
import re


# Verify the same native features before installation and inside the APK.
REQUIRED = (
    b"PG_H3_GATE fc2", b"PG_H3_GATE w2", b"PG_H3_FIR selected", b"PG_H3_SNAKE tiled",
    b"PG_AV_READ", b"PG_AV_WRITE", b"PG_AV_DRAFT", b"PG_AV_REPLAY conditioning_skipped",
    b"PG_REPEAT_TEXT hit", b"PG_STREAM_DEPTH", b"PG_STREAM depth=", b"draft frame delivery stopped",
    b"PG_H3_REFINE reused", b"PG_H3_REFINE staged", b"PG_H3_HALF_ROPE selected",
    b"PG_H3_CONV_F32 residual", b"PG_H3_CONV_F32 output",
    b"PG_H3_ROW_MERGE selected", b"PG_H3_DIRECT_V selected",
    b"PG_H3_MOD affine", b"PG_H3_MOD residual", b"PG_H3_FIT_TILES selected", b"PG_H3_AUDIO_F32",
    b"PG_MOSS_PROJECTION reused", b"PG_MOSS_PROJECTION stage queued", b"MOSS queued text staged",
    b"PG_AV_SAVED", b"PG_CFG_FADE", b"PG_MOSS_CONTEXT_8192", b"PG_SFT4", b"PG_DENOISE4",
    b"NM_H3_CLIPPROJ",
)


def check_engine(payload):
    for marker in REQUIRED:
        if marker not in payload:
            raise ValueError("Missing StreamCore feature marker " + marker.decode("ascii"))


def h3_sizes(catalog):
    fast = catalog.split("val MINIMAX_H3: ModelSpec =", 1)[1].split(").copy(", 1)[0]
    reference = catalog.split("val MINIMAX_H3_REF: ModelSpec =", 1)[1].split(").copy(", 1)[0]
    sizes = re.findall(r"RemoteFile\([^\n]*?,\s*([\d_]+)L\)", fast + reference)
    sizes += re.findall(r"const val H3_REF_DIT_BYTES\s*=\s*([\d_]+)L", catalog)
    if len(sizes) != 8:
        raise ValueError("Review changed H3 pack declarations before distribution")
    return {int(value.replace("_", "")) for value in sizes}


def check_members(entries, sizes):
    seen = set()
    for member in entries:
        name = member.filename
        if name in seen:
            raise ValueError("Duplicate APK member " + name)
        seen.add(name)
        if name.lower().endswith((".gguf", ".safetensors")) or member.file_size in sizes:
            raise ValueError("Unexpected external model in APK " + name)

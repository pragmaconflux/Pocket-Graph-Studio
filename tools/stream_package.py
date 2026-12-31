"""Offline checks for the external-weight Studio build."""
import re


REQUIRED = (b"PG_AV_READ", b"PG_AV_WRITE", b"PG_AV_DRAFT", b"PG_AV_REPLAY conditioning_skipped",
            b"PG_REPEAT_TEXT hit", b"PG_STREAM_DEPTH", b"PG_STREAM depth=", b"draft frame delivery stopped")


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

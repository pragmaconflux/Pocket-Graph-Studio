"""Run every offline check against the current build.

    python tools/check_all.py            all checks, including hashes of the full model files
    python tools/check_all.py --quick    skip the checks that read several gigabytes
    python tools/check_all.py 084 087    only checks whose name contains one of these

Build first (tools/build-pocket.ps1 -Offline). Nothing is downloaded, installed or changed.
Set POCKETGRAPH_CHECK_HOME to the folder containing MOSS-S24-4step and Studio-Models.
Output files go to a temporary folder. The exit code is 1 when any check fails.
tools/shared/check_fd.c is not included. It needs an ARM64 build and the Unicorn emulator.
A check whose input is missing is reported as SKIP with the reason, never as a pass.
"""
from concurrent.futures import ThreadPoolExecutor
from threading import Lock
from pathlib import Path
import os
import shutil
import subprocess
import sys
import tempfile
import time
import zipfile

sys.stdout.reconfigure(errors="replace")
repo = Path(__file__).resolve().parents[1]
tools = repo / "tools"
home = Path(os.environ.get("POCKETGRAPH_CHECK_HOME") or repo.parent)
cache = Path(os.environ["LOCALAPPDATA"]) / "PocketGraph"
java = Path(os.environ.get("JAVA_HOME") or r"C:\Program Files\Android\openjdk\jdk-21.0.8") / "bin"
apk = repo / "app/build/outputs/apk/debug/app-debug.apk"
quick = "--quick" in sys.argv
only = [a for a in sys.argv[1:] if not a.startswith("-")]
if any(a.startswith("-") and a != "--quick" for a in sys.argv[1:]):
    sys.exit(__doc__)

tmp = Path(tempfile.mkdtemp(prefix="pg-checks-"))
classes = tmp / "classes"
example = tools / "fixtures/advanced-prompt.json"
workflow = repo / "workflows/PocketGraph-Refine-3072.json"
pack = home / "MOSS-S24-4step"
optional = home / "Optional"
encoder = home / "Studio-Models/Text-Encoders/Huihui-Qwen3.5-9B-abliterated.i1-Q4_0.gguf"
fixtures = tools / "fixtures/legacy-inputs.zip"
old = tmp / "legacy"


class Skip(Exception):
    pass


def need(*paths):
    for p in paths:
        if not Path(p).exists():
            raise Skip(f"missing {p}")


def first(folder, pattern):
    found = sorted(p for p in folder.glob(pattern) if "sources" not in p.name)
    if not found:
        raise SystemExit(f"Missing {pattern} in {folder}. Build the app first.")
    return found


def class_path():
    libs = cache / "gradle/caches/modules-2"
    kinds = ("ui-graphics", "ui-geometry", "ui-util", "ui-unit", "runtime")
    moved = cache / "gradle/caches/8.13/transforms"
    compose = [p for k in kinds for p in sorted(moved.glob(f"*/transformed/{k}-release/jars/classes.jar"))]
    build = [repo / "app/build/tmp/kotlin-classes/debug",
             repo / "app/build/intermediates/javac/debug/compileDebugJavaWithJavac/classes"]
    for p in build:
        if not p.exists():
            raise SystemExit(f"Missing {p}. Build the app first.")
    # The real JSON and Kotlin libraries must come before the stubs in android.jar.
    resources=repo / "app/build/intermediates/compile_and_runtime_not_namespaced_r_class_jar/debug/processDebugResources/R.jar"
    return [classes, *build, resources, cache / "json.jar", *first(libs, "**/kotlin-stdlib-2.0.21.jar"),
            *first(libs, "**/collection-jvm*.jar")[:1], *first(libs, "**/kotlinx-coroutines-core-jvm*.jar")[-1:],
            *compose, cache / "sdk/platforms/android-35/android.jar"]


def run(*cmd, env=None):
    p = subprocess.run([str(c) for c in cmd], cwd=repo, text=True, encoding="utf-8", errors="replace",
                       stdout=subprocess.PIPE, stderr=subprocess.STDOUT, env=env)
    if p.returncode:
        raise AssertionError(p.stdout.strip() or f"exit {p.returncode}")
    return p.stdout


def host(name, *args, needs=()):
    def go():
        need(*needs)
        inside = any(x.startswith("package ") for x in (tools / f"{name}.java").read_text("utf-8").splitlines())
        return run(java / "java", "-cp", paths, "com.abrah.nightmare." + name if inside else name, *args)
    return name, go


# The two standalone GL tests can fail in the Windows driver if they
# create contexts concurrently. Keep all other host checks parallel.
gpu_lock = Lock()


def python(name, *args, needs=(), modules=()):
    def go():
        need(*needs)
        for m in modules:
            if subprocess.run([sys.executable, "-c", f"import {m}"], capture_output=True).returncode:
                raise Skip(f"Python module {m} is not installed")
        if name.endswith("_gpu.py"):
            with gpu_lock:
                return run(sys.executable, tools / name, *args)
        return run(sys.executable, tools / name, *args)
    return Path(name).stem, go


def compiler():
    base = Path(os.environ.get("ProgramFiles", r"C:\Program Files")) / "Microsoft Visual Studio"
    found = sorted(base.glob("*/*/VC/Auxiliary/Build/vcvars64.bat"))
    if not found:
        raise Skip("Visual Studio C++ tools are not installed")
    return found[-1]


def native(source, *args, needs=()):
    name = Path(source).stem

    def go():
        need(*needs)
        out = tmp / name
        (out / "data").mkdir(parents=True)
        script = out / "build.bat"
        # Assertions must stay on, so NDEBUG is never defined here.
        script.write_text(f'@call "{compiler()}" >nul\n@cl /nologo /std:c++17 /EHsc "{tools / source}" '
                          f'/Fe:"{out / name}.exe" /Fo:"{out / name}.obj"\n')
        run("cmd", "/c", script)
        return run(out / f"{name}.exe", *args, env={**os.environ, "PG_STUDIO_DIR": str(out / "data")})
    return name, go


def package():
    need(apk)
    sdk = cache / "sdk/build-tools/34.0.0"
    run(java / "java", "-jar", sdk / "lib/apksigner.jar", "verify", apk)
    run(sdk / "zipalign.exe", "-c", "-p", "4", apk)
    info = run(sdk / "aapt.exe", "dump", "badging", apk)
    assert "package: name='app.pocketgraph.studio'" in info, "wrong package"
    for word in ("INTERNET", "ACCESS_LOCAL_NETWORK", "ACCESS_NETWORK_STATE"):
        assert f"android.permission.{word}'" not in info, f"unexpected permission {word}"
    newest = max(p.stat().st_mtime for p in (repo / "app/src/main").rglob("*") if p.is_file())
    assert apk.stat().st_mtime >= newest, "The APK is older than the source. Build again."
    return "Signed, aligned, current, no network permission " + info.split("versionName='")[1].split("'")[0]


def out(name):
    return tmp / name


def check_bitmap_cache():
    # Keep the minimal graphics doubles out of all other host checks.
    target = tmp / "bitmap"
    target.mkdir()
    run(java / "javac", "-encoding", "UTF-8", "-cp", paths, "-d", target,
        *sorted((tools / "engine").glob("*.java")))
    return run(java / "java", "-cp", str(target) + os.pathsep + paths, "CacheProbe")


def check_hardware():
    shapes = out("shapes")
    result = host("CheckHardware", shapes, apk, needs=[apk])[1]()
    return result + python("check_hardware.py", shapes, modules=["numpy", "onnxruntime"])[1]()


jobs = [
    ("CheckHardware", check_hardware),
    ("CheckBitmapCache", check_bitmap_cache),
    host("CheckEngine", workflow, needs=[workflow]),
    ("Check050Graphs", host("Check050")[1]),
    host("Check050", optional / "MOSS-Base-Transfer", needs=[optional / "MOSS-Base-Transfer"]),
    host("Check051", old, needs=[fixtures]),
    host("Check054"), host("Check055"), host("Check060"), host("Check070"),
    host("Check071", *(old / "Studio-Workflows-0.7.0" / n for n in
                       ("01-Neural-GPU-test.json", "02-Real-ESRGAN-original-and-2x.json")), needs=[fixtures]),
    host("Check080"), host("Check081", example, out("081.json"), needs=[example]),
    *(host(f"Check{n}", example, needs=[example]) for n in ("082", "083", "084", "085", "086", "087", "088", "089")),
    host("Check0811"),
    host("Check0812"),
    host("Check092"), host("Check094"), host("CheckRoadmap"), native("check_guidance.cpp"),
    host("CheckWorkflow", example, workflow, needs=[example, workflow]),
    host("CheckColdStart"), host("PolicyCheck"), host("TileCheck"),
    host("CheckPocket", home / "Archive/research/comfy-moss.json", out("pocket.json"),
         needs=[home / "Archive/research/comfy-moss.json"]),
    host("CheckStudio", home / "Archive/research/comfy-moss.json", out("studio.json"), home / "Archive/PocketGraph-MOSS.json",
         needs=[home / "Archive/research/comfy-moss.json", home / "Archive/PocketGraph-MOSS.json"]),
    host("CheckRuntime", apk, needs=[apk]),
    ("package", package),
    native("h3_audio_check.cpp"), native("check_fourstep.cpp"), native("check_studio54.cpp"), native("check_studio60.cpp"),
    native("shared/check_inputs.cpp", pack, needs=[pack]),
    python("check_neural.py", modules=["numpy", "onnxruntime"]),
    python("test_studio94_gpu.py", repo / "app/src/main/assets", modules=["moderngl", "onnxruntime"]),
    python("test_studio70_gpu.py", repo / "app/src/main/assets", modules=["moderngl"]),
]
# These read several gigabytes each, so only two run at a time.
heavy = [
    python("check_pack.py", apk, pack, needs=[apk, pack]),
    host("CheckShared", pack, needs=[pack]),
    host("Check056", pack, needs=[pack]),
    host("CheckEncoder", encoder, optional / "Huihui-Transfer",
         needs=[encoder]),
]


def attempt(job):
    name, go = job
    began = time.monotonic()
    try:
        text, state = go().strip(), "PASS"
    except Skip as e:
        text, state = str(e), "SKIP"
    except Exception as e:
        text, state = str(e) or repr(e), "FAIL"
    lines = text.splitlines() or [""]
    print(f"{state}  {name:<18}{time.monotonic() - began:6.1f} s  {lines[-1][:110]}", flush=True)
    if state == "FAIL":
        print("\n".join("      " + x for x in lines[-14:]), flush=True)
    return state


def chosen(group):
    return [j for j in group if not only or any(o.lower() in j[0].lower() for o in only)]


try:
    classes.mkdir()
    if fixtures.exists():
        with zipfile.ZipFile(fixtures) as z:
            z.extractall(old)
    paths = os.pathsep.join(map(str, class_path()))
    sources = [p for pat in ("Check*.java", "PolicyCheck.java", "TileCheck.java") for p in sorted(tools.glob(pat))]
    listed = {name for name, _ in jobs + heavy}
    forgotten = [p.stem for p in sources if p.stem not in listed]
    if forgotten:
        raise SystemExit("Not in the list above: " + ", ".join(forgotten))
    print(f"Compiling {len(sources)} host checks", flush=True)
    run(java / "javac", "-encoding", "UTF-8", "-nowarn", "-cp", paths, "-d", classes, *sources)
    large = [] if quick else chosen(heavy)
    with ThreadPoolExecutor(2) as slow, ThreadPoolExecutor(4) as pool:
        later = slow.map(attempt, large)
        states = list(pool.map(attempt, chosen(jobs))) + list(later)
    if quick:
        print("SKIP  model file hashes (--quick)")
    print(f"\n{states.count('PASS')} passed, {states.count('FAIL')} failed, {states.count('SKIP')} skipped")
    if not states:
        raise SystemExit("No check matches " + ", ".join(only))
    code = 1 if "FAIL" in states else 0
finally:
    shutil.rmtree(tmp, ignore_errors=True)
sys.exit(code)

"""Build the on-device engine with the Android NDK and place it under jniLibs."""
from pathlib import Path
import os
import platform
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
TARGETS = {"arm64-v8a": "aarch64-linux-android", "x86_64": "x86_64-linux-android"}
HOST = {"Windows": "windows", "Darwin": "darwin", "Linux": "linux"}[platform.system()]
BIN = Path(os.environ["ANDROID_NDK_HOME"]) / "toolchains/llvm/prebuilt" / (HOST + "-x86_64") / "bin"


def build(abi):
    target = TARGETS[abi]
    config = target.replace("-", "_")
    env = os.environ.copy()
    cc = str(BIN / (target + "26-clang" + (".cmd" if HOST == "windows" else "")))
    env["CC_" + config] = cc
    env["AR_" + config] = str(BIN / ("llvm-ar.exe" if HOST == "windows" else "llvm-ar"))
    env["CARGO_TARGET_" + config.upper() + "_LINKER"] = cc
    env["CARGO_TARGET_" + config.upper() + "_RUSTFLAGS"] = "-C link-arg=-Wl,-z,max-page-size=16384"
    subprocess.run(["cargo", "build", "--locked", "--release", "--target", target],
                   env=env, cwd=ROOT / "core", check=True)
    out = ROOT / "app/src/main/jniLibs" / abi
    out.mkdir(parents=True, exist_ok=True)
    shutil.copy2(ROOT / "core/target" / target / "release/libbandcore.so", out)


if __name__ == "__main__":
    for architecture in sys.argv[1:] or TARGETS:
        build(architecture)

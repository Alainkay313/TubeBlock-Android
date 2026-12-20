#!/usr/bin/env python3
"""Fetch checked source archives for the extractor and its runtime dependencies."""
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SOURCES = ROOT / "third_party" / "sources"
DIGESTS = {
    "NewPipeExtractor-v0.26.5-source.zip": "59a67ac0391985f2881f9dff6c4973b9ac776b8fe9ae52eab667354c6019b293",
    "NewPipeExtractor-v0.26.5-sources.jar": "693c1e23cfaae77af3693af2441261ab89d55a89b11a35d36ecdec03dbb4e7c8",
    "jsoup-sources.jar": "3aed3e38ec1e0373eb6755213b01d197802f858850bce20e63d99c93e08818bc",
    "jsr305-sources.jar": "1c9e85e272d0708c6a591dc74828c71603053b48cc75ae83cce56912a2aa063b",
    "nanojson-sources.jar": "a4ac5f0d7163220039527b45cc846df44e66a3293ac10af85a2d35b204a8e82d",
    "protobuf-javalite-sources.jar": "de71721d787177c241461f8c4b36ae16394bffeb1e7dcbc0a85e76a5d943b124",
    "rhino-sources.jar": "2303a0e5aa222faae0b95865c25442da89ec14c0fc81ac1608f2a6095e3d2459",
}


def verify(file, name):
    if hashlib.sha256(file.read_bytes()).hexdigest() != DIGESTS[name]:
        raise SystemExit(f"Unexpected checksum for {name}")


def main():
    deps = json.loads((ROOT / "tools/dependencies.json").read_text())
    urls = {d["name"][:-4] + "-sources.jar": d["url"][:-4] + "-sources.jar"
            for d in deps if d["kind"] == "runtime"}
    urls["NewPipeExtractor-v0.26.5-source.zip"] = (
        "https://codeload.github.com/TeamNewPipe/NewPipeExtractor/zip/refs/tags/v0.26.5")
    SOURCES.mkdir(exist_ok=True, parents=True)
    for name, url in urls.items():
        dest = SOURCES / name
        if dest.exists():
            verify(dest, name)
        else:
            with tempfile.TemporaryDirectory(dir=SOURCES) as folder:
                temp = Path(folder) / name
                subprocess.run(["curl", "-fsSL", "--max-time", "180", "--retry", "2",
                                "--proto", "=https", url, "-o", temp], check=True)
                verify(temp, name)
                temp.replace(dest)
        print(f"Verified {name}")


if __name__ == "__main__":
    main()

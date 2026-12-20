#!/usr/bin/env python3
"""Fetch or verify pinned build inputs. No network access unless --fetch is supplied."""
import hashlib
import json
import pathlib
import subprocess
import sys

root = pathlib.Path(__file__).resolve().parent.parent
destination = root / "build" / "dependencies"
destination.mkdir(parents=True, exist_ok=True)
items = json.loads((root / "tools" / "dependencies.json").read_text())
for item in items:
    target = destination / item["name"]
    if not target.exists() and "--fetch" in sys.argv:
        partial = target.with_suffix(".tmp")
        subprocess.run(["curl", "--fail", "--location", "--silent", "--show-error",
                        "--connect-timeout", "20", "--max-time", "120", item["url"], "-o", str(partial)], check=True)
        if hashlib.sha256(partial.read_bytes()).hexdigest() != item["sha256"]:
            partial.unlink()
            raise SystemExit(f"Checksum mismatch: {item['name']}")
        partial.replace(target)
    if not target.exists():
        raise SystemExit("Missing build dependency. Run: python3 tools/dependencies.py --fetch")
    if hashlib.sha256(target.read_bytes()).hexdigest() != item["sha256"]:
        raise SystemExit(f"Checksum mismatch: {item['name']}")
    if item["kind"] == "runtime":
        print(target)

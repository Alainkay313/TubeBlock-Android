#!/usr/bin/env python3
"""Preserve non-class resources required by Rhino/jsoup in the standalone APK."""
import pathlib
import sys
import zipfile

with zipfile.ZipFile(sys.argv[1], "a", compression=zipfile.ZIP_DEFLATED) as apk:
    existing = set(apk.namelist())
    for jar_path in sys.argv[2:]:
        with zipfile.ZipFile(jar_path) as jar:
            for name in jar.namelist():
                if name.endswith(("/", ".class")) or name.startswith("META-INF/") or name in existing:
                    continue
                if pathlib.PurePosixPath(name).is_absolute() or ".." in pathlib.PurePosixPath(name).parts:
                    raise SystemExit("Unsafe resource path")
                apk.writestr(name, jar.read(name))
                existing.add(name)

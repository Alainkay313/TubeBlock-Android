#!/usr/bin/env python3
"""Package application/L8 DEX separately and reject duplicate class definitions."""
import pathlib
import struct
import sys
import zipfile


def definitions(data):
    if not data.startswith(b"dex\n"):
        raise ValueError("Not a DEX file")
    def u32(offset):
        return struct.unpack_from("<I", data, offset)[0]
    strings_count, strings_offset = u32(56), u32(60)
    strings = []
    for i in range(strings_count):
        offset = u32(strings_offset + 4 * i)
        while data[offset] & 128:
            offset += 1
        offset += 1
        end = data.index(b"\0", offset)
        strings.append(data[offset:end])
    types_count, types_offset = u32(64), u32(68)
    types = [strings[u32(types_offset + i * 4)] for i in range(types_count)]
    count, offset = u32(96), u32(100)
    return {types[u32(offset + i * 32)] for i in range(count)}


seen = set()
index = 1
with zipfile.ZipFile(sys.argv[1], "a", compression=zipfile.ZIP_DEFLATED) as apk:
    for folder in sys.argv[2:]:
        for path in sorted(pathlib.Path(folder).glob("*.dex")):
            data = path.read_bytes()
            classes = definitions(data)
            duplicates = classes & seen
            if duplicates:
                raise SystemExit("Duplicate DEX classes: " + repr(sorted(duplicates)[:5]))
            seen.update(classes)
            name = "classes.dex" if index == 1 else f"classes{index}.dex"
            apk.writestr(name, data)
            index += 1
print(f"Packaged {index - 1} DEX files, {len(seen)} unique classes")

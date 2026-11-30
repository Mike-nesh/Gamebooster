#!/usr/bin/env python3
"""Verify native ELF LOAD segments and APK ZIP entries for 16 KiB pages.

Uses only Python standard library. Exit nonzero if any JNI library fails.
Usage: python tools/verify_native_16kb.py path/to/app-debug.apk
"""
import argparse
import struct
import sys
import zipfile
from collections import Counter
from pathlib import Path

PAGE = 16384
ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64")


def analyze_elf(payload: bytes):
    if payload[:4] != b"\x7fELF":
        return [], "not an ELF binary"
    elf_class = payload[4]
    byte_order = "<" if payload[5] == 1 else ">" if payload[5] == 2 else None
    if byte_order is None:
        return [], "unknown ELF byte order"
    if elf_class == 2:
        if len(payload) < 64:
            return [], "truncated ELF64 header"
        phoff = struct.unpack_from(byte_order + "Q", payload, 32)[0]
        phentsize, phnum = struct.unpack_from(byte_order + "HH", payload, 54)
        min_entry = 56
        unpack_ph = lambda pos: (
            struct.unpack_from(byte_order + "I", payload, pos)[0],
            struct.unpack_from(byte_order + "QQ", payload, pos + 8),
            struct.unpack_from(byte_order + "Q", payload, pos + 48)[0],
        )
    elif elf_class == 1:
        if len(payload) < 52:
            return [], "truncated ELF32 header"
        phoff = struct.unpack_from(byte_order + "I", payload, 28)[0]
        phentsize, phnum = struct.unpack_from(byte_order + "HH", payload, 42)
        min_entry = 32
        unpack_ph = lambda pos: (
            struct.unpack_from(byte_order + "I", payload, pos)[0],
            struct.unpack_from(byte_order + "II", payload, pos + 4),
            struct.unpack_from(byte_order + "I", payload, pos + 28)[0],
        )
    else:
        return [], "unsupported ELF class"
    if phentsize < min_entry or phoff + phnum * phentsize > len(payload):
        return [], "invalid ELF program header table"
    load = []
    for i in range(phnum):
        typ, (offset, vaddr), align = unpack_ph(phoff + i * phentsize)
        if typ == 1:
            load.append((align, offset, vaddr))
    if not load:
        return [], "ELF has no PT_LOAD segments"
    return load, None


def data_offset(apk, info):
    apk.seek(info.header_offset)
    head = apk.read(30)
    if len(head) != 30 or head[:4] != b"PK\x03\x04":
        raise ValueError("invalid ZIP local file header")
    name_len, extra_len = struct.unpack_from("<HH", head, 26)
    return info.header_offset + 30 + name_len + extra_len


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", type=Path)
    parser.add_argument("--require-abis", default="arm64-v8a,armeabi-v7a,x86,x86_64")
    args = parser.parse_args()
    problems = []
    counts = Counter()
    required = set(filter(None, args.require_abis.split(",")))
    with zipfile.ZipFile(args.apk) as archive, args.apk.open("rb") as apk:
        libraries = [i for i in archive.infolist() if i.filename.startswith("lib/") and i.filename.endswith(".so")]
        for info in sorted(libraries, key=lambda i: i.filename):
            path = info.filename
            parts = path.split("/")
            abi = parts[1] if len(parts) == 3 else "UNKNOWN"
            counts[abi] += 1
            segments, error = analyze_elf(archive.read(info))
            offset = data_offset(apk, info)
            zip_ok = info.compress_type != zipfile.ZIP_STORED or (offset % PAGE == 0)
            elf_ok = error is None and all(
                align >= PAGE and (f_offset - vaddr) % PAGE == 0
                for align, f_offset, vaddr in segments
            )
            alignments = ",".join(hex(p[0]) for p in segments) or "none"
            status = "OK" if elf_ok and zip_ok else "FAIL"
            print(f"{status:4} {path:72} ELF_LOAD={alignments:24} ZIP={offset % PAGE:5} {error or ''}")
            if not elf_ok or not zip_ok:
                problems.append(path)
        embedded_elfs = 0
        for info in archive.infolist():
            if info.is_dir() or info.filename.startswith("lib/"):
                continue
            with archive.open(info) as stream:
                magic = stream.read(4)
            if magic != b"\x7fELF":
                continue
            embedded_elfs += 1
            segments, error = analyze_elf(archive.read(info))
            elf_ok = error is None and all(
                align >= PAGE and (f_offset - vaddr) % PAGE == 0
                for align, f_offset, vaddr in segments
            )
            alignments = ",".join(hex(p[0]) for p in segments) or "none"
            status = "OK" if elf_ok else "FAIL"
            print(f"{status:4} {info.filename:72} ELF_LOAD={alignments:24} EMBEDDED_ASSET {error or ''}")
            if not elf_ok:
                problems.append(info.filename)
        for abi in sorted(required):
            if abi not in counts:
                problems.append(f"missing ABI {abi}")
    print(f"\nSO_COUNT={len(libraries)} ASSET_ELF_COUNT={embedded_elfs} ABI_COUNTS={dict(counts)} FAILED={len(problems)}")
    for issue in problems:
        print("BLOCKER:", issue)
    if not libraries or problems:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())

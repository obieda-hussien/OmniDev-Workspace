#!/usr/bin/env python3
"""Prove the method-size guard reads a real class file and fires on the right side of the limit.

The fixture is a class file written byte by byte, so the test needs no JDK and runs anywhere.
"""

from __future__ import annotations

import struct
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
CHECKER = HERE / "check_method_size.py"

CLASS_NAME = "AgentPipeline$execute$1.class"
METHOD = "invokeSuspend"


def _utf8(text: str) -> bytes:
    raw = text.encode("utf-8")
    return b"\x01" + struct.pack(">H", len(raw)) + raw


def build_class(method: str, code_bytes: int) -> bytes:
    """A minimal, valid class file with one method whose body is ``code_bytes`` of NOPs."""
    pool_entries = [
        _utf8("Fixture"),                # 1
        b"\x07" + struct.pack(">H", 1),  # 2 Class -> Fixture
        _utf8("java/lang/Object"),       # 3
        b"\x07" + struct.pack(">H", 3),  # 4 Class -> Object
        _utf8(method),                   # 5
        _utf8("()V"),                    # 6
        _utf8("Code"),                   # 7
    ]
    out = bytearray()
    out += struct.pack(">IHH", 0xCAFEBABE, 0, 52)
    out += struct.pack(">H", len(pool_entries) + 1)
    for entry in pool_entries:
        out += entry
    out += struct.pack(">HHH", 0x0021, 2, 4)  # access, this, super
    out += struct.pack(">H", 0)               # interfaces
    out += struct.pack(">H", 0)               # fields
    out += struct.pack(">H", 1)               # methods
    code = b"\x00" * code_bytes               # nop
    attribute_body = struct.pack(">HHI", 0, 0, len(code)) + code
    out += struct.pack(">HHHH", 0x0009, 5, 6, 1)  # access, name, descriptor, attributes
    out += struct.pack(">HI", 7, len(attribute_body))
    out += attribute_body
    out += struct.pack(">H", 0)               # class attributes
    return bytes(out)


def run(root: Path, max_bytes: int, require: bool = False) -> subprocess.CompletedProcess:
    command = [sys.executable, str(CHECKER), "--root", str(root), "--class-name", CLASS_NAME,
               "--method", METHOD, "--max-bytes", str(max_bytes)]
    if require:
        command.append("--require")
    return subprocess.run(command, capture_output=True, text=True)


def main() -> int:
    failures = []
    with tempfile.TemporaryDirectory() as directory:
        root = Path(directory) / "classes" / "oemRelease"
        root.mkdir(parents=True)
        (root / CLASS_NAME).write_bytes(build_class(METHOD, 40_000))

        under = run(Path(directory), 60_000)
        print("under the guard:", under.stdout.strip() or under.stderr.strip())
        if under.returncode != 0:
            failures.append("a 40000-byte method was rejected by a 60000-byte guard")
        if "40000 bytes" not in under.stdout:
            failures.append("the report does not state the measured size")

        over = run(Path(directory), 30_000)
        print("over the guard:", (over.stdout + over.stderr).strip())
        if over.returncode == 0:
            failures.append("a 40000-byte method passed a 30000-byte guard")
        if "40000 bytes" not in over.stderr or "30000" not in over.stderr:
            failures.append("the failure does not state the size and the guard")
        if "65535" not in over.stderr:
            failures.append("the failure does not state the JVM limit")

        missing = run(Path(directory) / "absent", 60_000)
        if missing.returncode == 0:
            failures.append("a missing root was accepted instead of reported")

        empty = Path(directory) / "empty"
        empty.mkdir()
        if run(empty, 60_000).returncode != 0:
            failures.append("an empty tree failed without --require")
        if run(empty, 60_000, require=True).returncode == 0:
            failures.append("--require accepted an empty tree, so a moved build path would disable the guard")

    for failure in failures:
        print(f"error: {failure}", file=sys.stderr)
    if failures:
        return 1
    print("method-size guard: 7 checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())

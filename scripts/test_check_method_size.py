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
CLASS_PREFIX = "AgentPipeline$execute$1$"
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


def build_multi_class(methods: list) -> bytes:
    """A class file with several methods, each body ``code_bytes`` of NOPs."""
    pool = [
        _utf8("Fixture"),                # 1
        b"\x07" + struct.pack(">H", 1),  # 2 Class -> Fixture
        _utf8("java/lang/Object"),       # 3
        b"\x07" + struct.pack(">H", 3),  # 4 Class -> Object
        _utf8("()V"),                    # 5
        _utf8("Code"),                   # 6
    ]
    name_index = {}
    for name, _ in methods:
        name_index[name] = len(pool) + 1
        pool.append(_utf8(name))
    out = bytearray()
    out += struct.pack(">IHH", 0xCAFEBABE, 0, 52)
    out += struct.pack(">H", len(pool) + 1)
    for entry in pool:
        out += entry
    out += struct.pack(">HHH", 0x0021, 2, 4)  # access, this, super
    out += struct.pack(">H", 0)               # interfaces
    out += struct.pack(">H", 0)               # fields
    out += struct.pack(">H", len(methods))    # methods
    for name, code_bytes in methods:
        code = b"\x00" * code_bytes
        attribute_body = struct.pack(">HHI", 0, 0, len(code)) + code
        out += struct.pack(">HHHH", 0x0009, name_index[name], 5, 1)
        out += struct.pack(">HI", 6, len(attribute_body))
        out += attribute_body
    out += struct.pack(">H", 0)               # class attributes
    return bytes(out)


def run(root: Path, max_bytes: int, require: bool = False) -> subprocess.CompletedProcess:
    command = [sys.executable, str(CHECKER), "--root", str(root), "--class-name", CLASS_NAME,
               "--method", METHOD, "--max-bytes", str(max_bytes)]
    if require:
        command.append("--require")
    return subprocess.run(command, capture_output=True, text=True)


def run_any(root: Path, max_bytes: int, require: bool = False) -> subprocess.CompletedProcess:
    command = [sys.executable, str(CHECKER), "--root", str(root), "--class-name", CLASS_NAME,
               "--any-method", "--max-bytes", str(max_bytes)]
    if require:
        command.append("--require")
    return subprocess.run(command, capture_output=True, text=True)


def run_prefix(root: Path, max_bytes: int, require: bool = False) -> subprocess.CompletedProcess:
    command = [sys.executable, str(CHECKER), "--root", str(root), "--class-name-prefix", CLASS_PREFIX,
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

        # A block moved out of the lambda lands in a new class. Prefix mode must follow it and
        # guard the largest of them, not the one class name the extraction started with.
        moved_root = Path(directory) / "moved"
        nested = moved_root / "classes" / "oemRelease"
        nested.mkdir(parents=True)
        (nested / CLASS_NAME).write_bytes(build_class(METHOD, 40_000))
        (nested / (CLASS_PREFIX + "handleFinalAnswerPath$1.class")).write_bytes(build_class(METHOD, 50_000))
        (nested / (CLASS_PREFIX + "phase$1.class")).write_bytes(build_class(METHOD, 900))
        prefix_over = run_prefix(moved_root, 45_000)
        print("prefix over the guard:", (prefix_over.stdout + prefix_over.stderr).strip())
        if prefix_over.returncode == 0:
            failures.append("prefix mode passed a 50000-byte method under a 45000-byte guard")
        if "50000 bytes" not in prefix_over.stderr:
            failures.append("prefix mode did not name the oversized method and its size")
        prefix_under = run_prefix(moved_root, 60_000)
        if prefix_under.returncode != 0:
            failures.append("prefix mode rejected methods under the guard")
        if "50000 bytes" not in prefix_under.stdout:
            failures.append("prefix mode did not report the largest matching method")
        if run_prefix(Path(directory) / "absent", 60_000, require=True).returncode == 0:
            failures.append("prefix mode with --require accepted a tree with no matching class")

        # Code moved out of invokeSuspend can land in a synthetic method on the same class.
        # --any-method must guard that method too, or the number improves while the risk moves.
        shape = Path(directory) / "shape"
        flat = shape / "classes" / "oemRelease"
        flat.mkdir(parents=True)
        (flat / CLASS_NAME).write_bytes(build_multi_class([(METHOD, 40_000), ("handleFinalAnswerPath", 51_000)]))
        any_over = run_any(shape, 45_000)
        print("any-method over the guard:", (any_over.stdout + any_over.stderr).strip())
        if any_over.returncode == 0:
            failures.append("--any-method missed a 51000-byte synthetic method beside a 40000-byte invokeSuspend")
        if "51000 bytes" not in any_over.stderr:
            failures.append("--any-method did not name the oversized method and its size")
        if run_any(shape, 60_000).returncode != 0:
            failures.append("--any-method rejected a class whose methods are all under the guard")

    for failure in failures:
        print(f"error: {failure}", file=sys.stderr)
    if failures:
        return 1
    print("method-size guard: 13 checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())

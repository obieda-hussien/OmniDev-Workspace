#!/usr/bin/env python3
"""Fail when a compiled method is close to the JVM's 64 KB bytecode limit.

The JVM caps one method at 65535 bytes of bytecode. Kotlin compiles a lambda body into a
single ``invokeSuspend`` method, so ``AgentPipeline.execute`` -- one ``channelFlow`` lambda --
is one method, and every line added anywhere inside it counts against the same 65535 bytes.
When it goes over, the compiler reports "Method too large" on a lambda the author never
touched, and nothing in the build says how close it was.

This reads the compiled class file directly (no JDK tooling, no extra dependency), reports the
real figure for the method, and fails above a threshold below the hard limit so the wall is
seen before it is hit.
"""

from __future__ import annotations

import argparse
import struct
import sys
from dataclasses import dataclass
from pathlib import Path

JVM_METHOD_LIMIT = 65535

_UTF8 = 1
_INTEGER = 3
_FLOAT = 4
_LONG = 5
_DOUBLE = 6
_CLASS = 7
_STRING = 8
_FIELDREF = 9
_METHODREF = 10
_INTERFACE_METHODREF = 11
_NAME_AND_TYPE = 12
_METHOD_HANDLE = 15
_METHOD_TYPE = 16
_DYNAMIC = 17
_INVOKE_DYNAMIC = 18
_MODULE = 19
_PACKAGE = 20

_TWO_BYTE = {_CLASS, _STRING, _METHOD_TYPE, _MODULE, _PACKAGE}
_FOUR_BYTE = {_INTEGER, _FLOAT, _FIELDREF, _METHODREF, _INTERFACE_METHODREF, _NAME_AND_TYPE, _DYNAMIC, _INVOKE_DYNAMIC}
_EIGHT_BYTE = {_LONG, _DOUBLE}


class ClassFileError(Exception):
    pass


@dataclass(frozen=True)
class MethodCode:
    name: str
    descriptor: str
    code_bytes: int


class _Reader:
    def __init__(self, data: bytes) -> None:
        self._data = data
        self._offset = 0

    def take(self, count: int) -> bytes:
        end = self._offset + count
        if end > len(self._data):
            raise ClassFileError("truncated class file")
        chunk = self._data[self._offset:end]
        self._offset = end
        return chunk

    def u1(self) -> int:
        return self.take(1)[0]

    def u2(self) -> int:
        return struct.unpack(">H", self.take(2))[0]

    def u4(self) -> int:
        return struct.unpack(">I", self.take(4))[0]

    def skip(self, count: int) -> None:
        self.take(count)


def _read_constant_pool(reader: _Reader) -> list:
    """Return the pool indexed by slot; only UTF-8 entries keep their text."""
    count = reader.u2()
    pool = [None] * count
    index = 1
    while index < count:
        tag = reader.u1()
        if tag == _UTF8:
            length = reader.u2()
            pool[index] = reader.take(length).decode("utf-8", errors="replace")
        elif tag in _TWO_BYTE:
            reader.skip(2)
        elif tag in _FOUR_BYTE:
            reader.skip(4)
        elif tag in _EIGHT_BYTE:
            reader.skip(8)
            index += 1  # long and double occupy two slots
        elif tag == _METHOD_HANDLE:
            reader.skip(3)
        else:
            raise ClassFileError(f"unknown constant pool tag {tag} at slot {index}")
        index += 1
    return pool


def _read_members(reader: _Reader, pool: list, want_code: bool) -> list:
    members = []
    for _ in range(reader.u2()):
        reader.u2()  # access flags
        name_index = reader.u2()
        descriptor_index = reader.u2()
        code_bytes = 0
        for _ in range(reader.u2()):
            attribute_name = pool[reader.u2()]
            length = reader.u4()
            if want_code and attribute_name == "Code":
                body = _Reader(reader.take(length))
                body.u2()  # max stack
                body.u2()  # max locals
                code_bytes = body.u4()
            else:
                reader.skip(length)
        members.append(MethodCode(pool[name_index] or "", pool[descriptor_index] or "", code_bytes))
    return members


def read_methods(path: Path) -> list:
    """Every method declared in a class file, with the bytecode length of its body."""
    reader = _Reader(path.read_bytes())
    if reader.u4() != 0xCAFEBABE:
        raise ClassFileError("not a class file")
    reader.u2()  # minor
    reader.u2()  # major
    pool = _read_constant_pool(reader)
    reader.u2()  # access flags
    reader.u2()  # this class
    reader.u2()  # super class
    reader.skip(2 * reader.u2())  # interfaces
    _read_members(reader, pool, want_code=False)  # fields
    return _read_members(reader, pool, want_code=True)


def check(paths: list, method: str, max_bytes: int) -> int:
    failures = []
    checked = 0
    for path in paths:
        try:
            methods = read_methods(path)
        except ClassFileError as error:
            failures.append(f"{path}: {error}")
            continue
        for entry in methods:
            if entry.name != method:
                continue
            checked += 1
            headroom = max_bytes - entry.code_bytes
            verdict = "ok" if entry.code_bytes <= max_bytes else "FAIL"
            print(
                f"{verdict} {path.name} {entry.name}{entry.descriptor}: "
                f"{entry.code_bytes} bytes (guard {max_bytes}, JVM limit {JVM_METHOD_LIMIT}, "
                f"headroom {headroom})"
            )
            if entry.code_bytes > max_bytes:
                failures.append(
                    f"{path}: {entry.name} is {entry.code_bytes} bytes, above the {max_bytes}-byte guard "
                    f"(the JVM refuses a method over {JVM_METHOD_LIMIT}). Move a block out of the lambda "
                    f"into a private suspend function instead of adding to it."
                )
    if checked == 0:
        print(f"note: no method named {method!r} in {len(paths)} class file(s); nothing to check")
    for failure in failures:
        print(f"error: {failure}", file=sys.stderr)
    return 1 if failures else 0


def check_largest(paths: list, method: str | None, max_bytes: int) -> int:
    """Guard the largest matching method across every class in ``paths``.

    A block moved out of a lambda lands in a new class, so a single fixed class name stops
    watching it. With a name prefix the guard follows the code: whichever matching class now
    holds the biggest method is the one that fails.
    """
    measured = []
    failures = []
    for path in paths:
        try:
            methods = read_methods(path)
        except ClassFileError as error:
            failures.append(f"{path}: {error}")
            continue
        for entry in methods:
            if method is None or entry.name == method:
                measured.append((entry.code_bytes, path.name, entry.name + entry.descriptor))
    if not measured:
        label = "any method" if method is None else repr(method)
        print(f"note: no method matching {label} in {len(paths)} class file(s); nothing to check")
        for failure in failures:
            print(f"error: {failure}", file=sys.stderr)
        return 1 if failures else 0
    measured.sort(reverse=True)
    for size, name, signature in measured[:5]:
        verdict = "ok" if size <= max_bytes else "FAIL"
        print(
            f"{verdict} {name} {signature}: {size} bytes "
            f"(guard {max_bytes}, JVM limit {JVM_METHOD_LIMIT}, headroom {max_bytes - size})"
        )
    largest, name, signature = measured[0]
    if largest > max_bytes:
        failures.append(
            f"{name}: {signature} is {largest} bytes, above the {max_bytes}-byte guard "
            f"(the JVM refuses a method over {JVM_METHOD_LIMIT}). Move another block out of that lambda."
        )
    for failure in failures:
        print(f"error: {failure}", file=sys.stderr)
    return 1 if failures else 0


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", required=True, help="directory to search for class files")
    parser.add_argument("--class-name", help="class file name, such as 'AgentPipeline$execute$1.class'")
    parser.add_argument("--class-name-prefix",
                        help="match every class file whose name starts with this prefix and guard the largest "
                             "matching method, so a block moved into a new lambda cannot hide a second oversized method")
    parser.add_argument("--method", default="invokeSuspend", help="method to measure (default: invokeSuspend)")
    parser.add_argument("--any-method", action="store_true",
                        help="measure every method in the matched class and guard the largest, so code moved out of "
                             "invokeSuspend into a synthetic method on the same class is still watched")
    parser.add_argument("--max-bytes", type=int, default=60000, help="fail above this bytecode size (default: 60000)")
    parser.add_argument("--require", action="store_true",
                        help="fail when no matching class file is found, so a moved build path cannot silently disable the guard")
    args = parser.parse_args(argv)

    if not 0 < args.max_bytes < JVM_METHOD_LIMIT:
        print(f"error: --max-bytes must be between 1 and {JVM_METHOD_LIMIT}", file=sys.stderr)
        return 2

    root = Path(args.root)
    if not root.is_dir():
        print(f"error: {root} is not a directory", file=sys.stderr)
        return 2

    if bool(args.class_name) == bool(args.class_name_prefix):
        print("error: give exactly one of --class-name or --class-name-prefix", file=sys.stderr)
        return 2

    if args.class_name_prefix:
        prefix = args.class_name_prefix
        candidates = sorted(path for path in root.rglob("*.class") if path.is_file() and path.name.startswith(prefix))
        if not candidates:
            message = f"no class file starting with {prefix!r} under {root}; the guard did not run"
            if args.require:
                print(f"error: {message}", file=sys.stderr)
                return 1
            print(f"note: {message}")
            return 0
        return check_largest(candidates, args.method, args.max_bytes)

    if args.any_method and args.class_name_prefix:
        print("error: --any-method measures one named class; give --class-name", file=sys.stderr)
        return 2

    paths = sorted(path for path in root.rglob(args.class_name) if path.is_file())
    if not paths:
        message = f"no {args.class_name} under {root}; the guard did not run"
        if args.require:
            print(f"error: {message}", file=sys.stderr)
            return 1
        print(f"note: {message}")
        return 0
    if args.any_method:
        return check_largest(paths, None, args.max_bytes)
    return check(paths, args.method, args.max_bytes)


if __name__ == "__main__":
    sys.exit(main())

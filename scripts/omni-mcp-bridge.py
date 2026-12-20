#!/usr/bin/env python3
"""Omni device MCP bridge: an MCP server on your computer that drives the phone.

What it does, in order, and it says so before it does any of it:
  1. runs `adb forward` so a loopback port on THIS computer reaches the phone's bridge socket;
  2. connects and presents the token shown in Omni's Settings;
  3. speaks MCP on stdin/stdout and JSON-RPC to the phone.

The phone never listens on a network port. The only port is the one adb creates on your own
loopback interface, and it disappears when this script exits.

Standard library only. No pip, no virtualenv, one file.

Usage:
  OMNI_MCP_TOKEN=<token from Omni Settings> python3 scripts/omni-mcp-bridge.py --socket omni-mcp-xxxx
  python3 scripts/omni-mcp-bridge.py --socket omni-mcp-xxxx        # asks for the token
"""

import argparse
import getpass
import json
import os
import socket
import subprocess
import sys

AUTH_METHOD = "omni/auth"


def log(message):
    print(f"[omni-mcp-bridge] {message}", file=sys.stderr, flush=True)


def read_token():
    token = os.environ.get("OMNI_MCP_TOKEN", "").strip()
    if token:
        return token
    return getpass.getpass("Omni bridge token (Settings > Computer bridge): ").strip()


def forward(port, socket_name):
    command = ["adb", "forward", f"tcp:127.0.0.1:{port}", f"localabstract:{socket_name}"]
    log("about to run: " + " ".join(command))
    subprocess.run(command, check=True)


def remove_forward(port):
    try:
        subprocess.run(["adb", "forward", "--remove", f"tcp:127.0.0.1:{port}"], check=False)
    except Exception:
        pass


def main():
    parser = argparse.ArgumentParser(description="MCP bridge from this computer to the Omni device server.")
    parser.add_argument("--socket", required=True, help="Abstract socket name shown in Omni Settings.")
    parser.add_argument("--port", type=int, default=8765, help="Loopback port on this computer (default 8765).")
    parser.add_argument("--client-name", default="omni-mcp-bridge", help="Name the phone shows while connected.")
    parser.add_argument("--no-forward", action="store_true", help="Do not run adb; assume the forward exists.")
    args = parser.parse_args()

    log(f"socket: {args.socket}")
    log(f"loopback port on this computer: {args.port}")
    log(f"the phone will show this client as: {args.client_name}")
    log("the token is read from OMNI_MCP_TOKEN or asked for; it is never printed")

    token = read_token()
    if not token:
        log("no token, nothing to do")
        return 2

    if not args.no_forward:
        try:
            forward(args.port, args.socket)
        except (subprocess.CalledProcessError, FileNotFoundError) as error:
            log(f"adb forward failed: {error}")
            log("is adb installed, is the phone connected, and is the bridge switched on in Omni?")
            return 2

    try:
        connection = socket.create_connection(("127.0.0.1", args.port), timeout=15)
    except OSError as error:
        log(f"could not reach the phone bridge: {error}")
        return 2

    stream = connection.makefile("rwb")
    handshake = {
        "jsonrpc": "2.0",
        "id": 0,
        "method": AUTH_METHOD,
        "params": {"token": token, "client": args.client_name},
    }
    stream.write((json.dumps(handshake) + "\n").encode("utf-8"))
    stream.flush()
    reply = stream.readline()
    if not reply:
        log("the phone closed the connection during the handshake")
        return 2
    try:
        answer = json.loads(reply)
    except json.JSONDecodeError:
        log("the phone sent something that is not JSON")
        return 2
    if not answer.get("result", {}).get("ok"):
        log("the phone refused the token: " + json.dumps(answer.get("error", answer))[:200])
        log("rotate the token in Omni Settings and try again")
        return 2
    log("connected; speaking MCP on stdin/stdout")

    try:
        for line in sys.stdin:
            line = line.strip()
            if not line:
                continue
            stream.write((line + "\n").encode("utf-8"))
            stream.flush()
            response = stream.readline()
            if not response:
                log("the phone closed the connection")
                break
            sys.stdout.write(response.decode("utf-8"))
            sys.stdout.flush()
    except KeyboardInterrupt:
        log("stopped")
    finally:
        try:
            connection.close()
        except OSError:
            pass
        if not args.no_forward:
            remove_forward(args.port)
    return 0


if __name__ == "__main__":
    sys.exit(main())

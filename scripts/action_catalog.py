#!/usr/bin/env python3
"""Derive the action contract of every registered tool, and check the test's inventory against it.

A tool that takes an action must describe each action's own parameters: the actions in `allowedValues`, so an
invented action is refused by name, and each action-specific parameter in `requiredForActions`, so it is required
only for the actions that use it. `PackageInstallerContractTest` proved the shape on one tool; this derives it for
every registered tool from the same enumeration `tool_catalog.py` uses, so the rule cannot drift from the catalog
and a new action tool cannot join without being walked.

`--write` records the inventory the Kotlin test walks; `--check` fails when the source has moved away from it.
"""
from __future__ import annotations

import argparse
from pathlib import Path
import re

import tool_catalog

ROOT = tool_catalog.ROOT
INVENTORY = ROOT / 'app/src/test/resources/action-catalog.txt'
HEADER = '''# Every registered tool that declares actions, derived from the source by scripts/action_catalog.py.
#
# tool actions=<declared actions> conditional=<parameter>=<action|action>;... needs=<what walking it would take>
#
# The JVM test builds each tool from its own provider list and walks every action below through ToolCallPreflight. A
# tool the test cannot build carries `needs=`, saying what walking it would take
# - an instrumented test, a fake provider, a seam that does not exist yet. That line is work, not an excuse: a tool
# skipped here is exactly where a schema defect would survive unnoticed, and a list longer than a couple of entries
# is itself the finding.
'''


def parameter_calls(body: str) -> list[str]:
    """Each `ToolParameter(...)` call's own text, with balanced parentheses."""
    calls = []
    for match in re.finditer(r'ToolParameter\s*\(', body):
        depth = 0
        for index in range(match.end() - 1, len(body)):
            char = body[index]
            if char == '(':
                depth += 1
            elif char == ')':
                depth -= 1
                if depth == 0:
                    calls.append(body[match.end():index])
                    break
        else:
            raise ValueError('Unclosed ToolParameter')
    return calls


def literals(text: str) -> list[str]:
    return re.findall(r'"((?:[^"\\]|\\.)*)"', text)


def contract(body: str) -> dict | None:
    parameters = []
    for call in parameter_calls(body):
        name = literals(call)
        if not name:
            raise ValueError('ToolParameter without a literal name')
        allowed = re.search(r'allowedValues\s*=\s*listOf\(([^)]*)\)', call)
        for_actions = re.search(r'requiredForActions\s*=\s*listOf\(([^)]*)\)', call)
        required = re.search(r'required\s*=\s*(true|false)', call)
        parameters.append({
            'name': name[0],
            'allowed': literals(allowed.group(1)) if allowed else [],
            'actions': literals(for_actions.group(1)) if for_actions else [],
            'required': True if required is None else required.group(1) == 'true',
        })
    action = next((p for p in parameters if p['name'] == 'action'), None)
    if action is None or not action['allowed']:
        return None
    return {
        'actions': action['allowed'],
        'conditional': {p['name']: p['actions'] for p in parameters if p['name'] != 'action' and p['actions']},
    }


def inventory() -> dict[str, dict]:
    catalog = tool_catalog.inventory()['tools']
    tools: dict[str, dict] = {}
    for path in sorted({ROOT / value for value in catalog.values()}):
        source = path.read_text()
        for name, body in tool_catalog.definition_calls(path):
            found = contract(body)
            if found is not None:
                tools[name] = found
    return dict(sorted(tools.items()))


def render(tools: dict[str, dict], needs: dict[str, str]) -> str:
    lines = [HEADER]
    for name, found in tools.items():
        parts = [f'actions={",".join(found["actions"])}']
        if found['conditional']:
            parts.append('conditional=' + ';'.join(f'{param}={"|".join(actions)}' for param, actions in found['conditional'].items()))
        if name in needs:
            parts.append('needs=' + needs[name])
        lines.append(f'{name} ' + ' '.join(parts))
    return '\n'.join(lines) + '\n'


def recorded() -> dict[str, str]:
    """What the committed inventory says a tool needs, so `--check` keeps those notes with the source."""
    if not INVENTORY.is_file():
        return {}
    needs = {}
    for line in INVENTORY.read_text().splitlines():
        if not line or line.startswith('#'):
            continue
        name, _, rest = line.partition(' ')
        if ' needs=' in rest:
            needs[name] = rest.split(' needs=', 1)[1].strip()
    return needs


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--write', action='store_true')
    parser.add_argument('--check', action='store_true')
    args = parser.parse_args()
    tools = inventory()
    text = render(tools, recorded())
    if args.write:
        INVENTORY.parent.mkdir(parents=True, exist_ok=True)
        INVENTORY.write_text(text)
        print(f'{len(tools)} action-taking tools recorded in {INVENTORY.relative_to(ROOT)}')
        return
    if args.check:
        current = INVENTORY.read_text() if INVENTORY.is_file() else ''
        if current != text:
            raise SystemExit('action catalog inventory is stale; run python3 scripts/action_catalog.py --write')
        print(f'{len(tools)} action-taking tools match the recorded inventory')
        return
    print(text)


if __name__ == '__main__':
    main()

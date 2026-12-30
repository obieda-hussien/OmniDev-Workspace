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
# tool actions=<declared actions> conditional=<parameter>=<action|action>;... provider=<fully qualified object>
# or needs=<what walking it would take> when the JVM test cannot build it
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


def resolve_expression(source: str, expression: str) -> list[str] | None:
    """A same-file `val <name> = listOf(...)` behind an expression such as `allowedValues = accountActions`."""
    for name in re.findall(r'[A-Za-z_][\w]*', expression):
        match = re.search(r'\bval\s+' + re.escape(name) + r'\s*(?::[^=]+)?=\s*(?:listOf|setOf)\(([^)]*)\)', source)
        if match:
            found = literals(match.group(1))
            if found:
                return found
    return None


def contract(body: str, source: str = "") -> dict | None:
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
    if action is None:
        return None
    if not action['allowed']:
        expression = re.search(r'allowedValues\s*=\s*([^,)]+(?:\([^)]*\))?)', body)
        resolved = resolve_expression(source, expression.group(1)) if expression else None
        if not resolved:
            # The list is an expression this parser cannot read. Recording nothing would let the check pass while
            # those actions stay untested, so the tool is recorded as needing that expression resolved instead.
            return {'actions': [], 'conditional': {}, 'unresolved': (expression.group(1).strip() if expression else 'an expression')}
        action['allowed'] = resolved

    return {
        'actions': action['allowed'],
        'conditional': {p['name']: p['actions'] for p in parameters if p['name'] != 'action' and p['actions']},
    }


def owner(source: str, offset: int) -> str:
    """The object that declares the tool: the last `object` opened before its definition."""
    owners = [(m.start(), m.group(1)) for m in re.finditer(r'\bobject\s+(\w+)', source) if m.start() < offset]
    return owners[-1][1] if owners else 'inline' 


def flavor(path: Path) -> str:
    """The source set that owns the provider, so a flavor test walks what it can actually load."""
    parts = path.relative_to(ROOT).parts
    return parts[2] if len(parts) > 3 and parts[0] == 'app' and parts[1] == 'src' else 'main'


def provider(source: str, offset: int) -> str | None:
    """The innermost object whose body declares this tool, fully qualified, so the test needs no list of its own."""
    package = re.search(r'^package\s+([\w.]+)', source, re.M)
    if not package:
        raise ValueError('A provider file without a package')
    candidates = []
    for match in re.finditer(r'\bobject\s+(\w+)', source):
        opening = source.find('{', match.end())
        if opening < 0:
            continue
        depth = 0
        for index in range(opening, len(source)):
            if source[index] == '{':
                depth += 1
            elif source[index] == '}':
                depth -= 1
                if depth == 0:
                    break
        if opening < offset < index:
            body = source[opening:index]
            declares = bool(re.search(r'fun\s+(getToolDefinitions|getDefinitions|getToolDefs|definitions|definition)\s*\(', body))
            candidates.append((index - opening, declares, match.group(1)))
    if not candidates:
        return None
    # Innermost block that declares definitions; a nested helper without them is not the provider.
    declaring = [c for c in candidates if c[1]]
    chosen = min(declaring or candidates, key=lambda c: c[0])
    return f'{package.group(1)}.{chosen[2]}'


def inventory() -> dict[str, dict]:
    catalog = tool_catalog.inventory()['tools']
    tools: dict[str, dict] = {}
    for path in sorted({ROOT / value for value in catalog.values()}):
        source = path.read_text()
        for name, body, offset in tool_catalog.definition_calls(path):
            found = contract(body, source)
            if found is not None:
                tools[name] = dict(found, provider=provider(source, offset), source=str(path.relative_to(ROOT)))
    return dict(sorted(tools.items()))


def render(tools: dict[str, dict], needs: dict[str, str]) -> str:
    lines = [HEADER]
    for name, found in tools.items():
        if 'unresolved' in found:
            lines.append(f'{name} actions= needs=resolve {found["unresolved"]} so the walk can see its actions')
            continue
        parts = [f'actions={",".join(found["actions"])}']
        if found['conditional']:
            parts.append('conditional=' + ';'.join(f'{param}={"|".join(actions)}' for param, actions in found['conditional'].items()))
        if name in needs:
            parts.append('needs=' + needs[name])
        elif found['provider'] is None:
            parts.append('needs=declared inline in ' + found['source'] + '; walking it needs the composite manager, which requires a Context')
        else:
            parts.append('provider=' + found['provider'])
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

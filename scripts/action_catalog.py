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
# tool actions=<declared actions> conditional=<parameter>=<action|action>;... alternatives=<parameter>~<alias>~... provider=<fully qualified object>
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


def argument(body: str, name: str) -> str | None:
    """One named argument's own text, read with bracket and quote awareness so a nested call stays whole."""
    match = re.search(r'\b' + name + r'\s*=\s*', body)
    if not match:
        return None
    depth = 0
    quoted = False
    escaped = False
    start = match.end()
    for index in range(start, len(body)):
        char = body[index]
        if quoted:
            if escaped:
                escaped = False
            elif char == '\\':
                escaped = True
            elif char == '"':
                quoted = False
            continue
        if char == '"':
            quoted = True
        elif char in '([':
            depth += 1
        elif char in ')]':
            if depth == 0:
                return body[start:index].strip()
            depth -= 1
        elif char == ',' and depth == 0:
            return body[start:index].strip()
    return body[start:].strip()


def literals(text: str) -> list[str]:
    return re.findall(r'"((?:[^"\\]|\\.)*)"', text)


CONSTANT = re.compile(r'\bval\s+(\w+)\s*(?::[^=]+)?=\s*')
SUFFIX = re.compile(r'\.(?:sorted|toList|toSet|distinct|filterNotNull)\(\)$')
INDEX = None


def sources() -> list[Path]:
    """Every Kotlin source a constant can be read from: the whole app source tree, all flavors."""
    return sorted((ROOT / 'app/src').rglob('*.kt'))


def value_text(source: str, start: int) -> str:
    """A `val`'s own expression, read with bracket and quote awareness."""
    depth = 0
    quoted = False
    escaped = False
    for index in range(start, len(source)):
        char = source[index]
        if quoted:
            if escaped:
                escaped = False
            elif char == '\\':
                escaped = True
            elif char == '"':
                quoted = False
            continue
        if char == '"':
            quoted = True
        elif char in '([{':
            depth += 1
        elif char in ')]}':
            if depth == 0:
                return source[start:index].strip()
            depth -= 1
        elif char in '\n' and depth == 0:
            return source[start:index].strip()
    return source[start:].strip()


def constant_index() -> dict:
    """Constants by owner object and by bare name, kept as expressions so a chain resolves instead of being guessed."""
    by_owner: dict[str, dict[str, str]] = {}
    by_name: dict[str, list[tuple[str | None, str]]] = {}
    for path in sources():
        source = path.read_text()
        owners = [(m.start(), m.group(1)) for m in re.finditer(r'\bobject\s+(\w+)', source)]
        for match in CONSTANT.finditer(source):
            name = match.group(1)
            raw = value_text(source, match.end())
            if not raw or raw.startswith(('fun ', 'object ', 'class ')):
                continue
            owner = [o for start, o in owners if start < match.start()]
            owner_name = owner[-1] if owner else None
            if owner_name:
                by_owner.setdefault(owner_name, {})[name] = raw
            by_name.setdefault(name, []).append((owner_name, raw))
    return {'owner': by_owner, 'name': by_name}


def named_expression(part: str, index: dict, scope: str | None) -> str | None:
    """The expression a name or `Owner.name` stands for, so a chain of constants can be followed."""
    owner, _, name = part.rpartition('.')
    if owner:
        return index['owner'].get(owner, {}).get(name)
    candidates = index['name'].get(part, [])
    scoped = [raw for owner_name, raw in candidates if owner_name == scope]
    if scoped:
        return scoped[0]
    if len(candidates) == 1:
        return candidates[0][1]
    if len({raw for _, raw in candidates}) == 1:
        # The same name declared in several files with the same value: the value is not ambiguous.
        return candidates[0][1]
    return None


def resolve_part(part: str, index: dict, scope: str | None, depth: int = 0) -> list[str] | None:
    if depth > 8:
        return None
    part = SUFFIX.sub('', part.strip()).strip()
    if not part:
        return None
    if '+' in part:
        return resolve_expression(part, scope)
    # A tool that declares its actions as a map and derives its action list from the keys is still writing them
    # out; reading `map.keys` as the keys of a literal `mapOf(...)` keeps one source of truth in the tool.
    keys_of = re.match(r'(.*)\.keys$', part, re.S)
    if keys_of:
        raw = named_expression(keys_of.group(1).strip(), index, scope)
        return resolve_part(raw, index, scope, depth + 1) if raw else None
    opened_map = re.match(r'mapOf\((.*)\)$', part, re.S)
    if opened_map:
        return re.findall(r'"([^"]+)"\s+to\b', opened_map.group(1))
    opened = re.match(r'(?:listOf|setOf)\((.*)\)$', part, re.S)
    if opened:
        items = [item.strip() for item in opened.group(1).split(',') if item.strip()]
        values: list[str] = []
        for item in items:
            resolved = resolve_part(item, index, scope, depth + 1)
            if resolved is None:
                return None
            values += resolved
        return values
    if part.startswith('"'):
        return literals(part)
    owner, _, name = part.rpartition('.')
    if owner:
        raw = named_expression(part, index, scope)
        return resolve_part(raw, index, owner, depth + 1) if raw else None
    chosen = named_expression(part, index, scope)
    return resolve_part(chosen, index, scope, depth + 1) if chosen else None


def resolve_expression(expression: str, scope: str | None = None) -> list[str] | None:
    """An action list behind an expression: a literal, a constant, a `+` of lists, or a policy object's action."""
    global INDEX
    if INDEX is None:
        INDEX = constant_index()
    parts = []
    depth = 0
    current = ''
    quoted = False
    for char in expression:
        if quoted:
            current += char
            if char == '"':
                quoted = False
            continue
        if char == '"':
            quoted = True
        elif char in '([':
            depth += 1
        elif char in ')]':
            depth -= 1
        if char == '+' and depth == 0:
            parts.append(current)
            current = ''
        else:
            current += char
    parts.append(current)
    values: list[str] = []
    for part in parts:
        resolved = resolve_part(part, INDEX, scope)
        if resolved is None:
            return None
        values += resolved
    return values or None


def contract(body: str, source: str = "", scope: str | None = None) -> dict | None:
    parameters = []
    for call in parameter_calls(body):
        name = literals(call)
        if not name:
            raise ValueError('ToolParameter without a literal name')
        allowed_raw = argument(call, 'allowedValues')
        # The same resolution the action list gets: a tool may name its actions or the parameters that need them
        # through a constant, and reading only a literal `listOf(...)` would record a shorter list than the tool has.
        actions_raw = argument(call, 'requiredForActions')
        aliases_raw = argument(call, 'satisfiedBy')
        required = re.search(r'required\s*=\s*(true|false)', call)
        parameters.append({
            'name': name[0],
            'allowed_raw': allowed_raw,
            'actions': resolve_expression(actions_raw, scope) if actions_raw else [],
            'required': True if required is None else required.group(1) == 'true',
            'aliases': resolve_expression(aliases_raw, scope) if aliases_raw else [],
        })
    action = next((p for p in parameters if p['name'] == 'action'), None)
    if action is None:
        return None
    expression = action['allowed_raw']
    if not expression:
        return {'actions': [], 'conditional': {}, 'alternatives': {}, 'unresolved': ''}
    resolved = resolve_expression(expression, scope)
    if not resolved:
        # The list is an expression this parser cannot read. Recording nothing would let the check pass while
        # those actions stay untested, so the tool is recorded as needing that expression resolved instead.
        return {'actions': [], 'conditional': {}, 'alternatives': {}, 'unresolved': expression.strip()}

    return {
        'actions': resolved,
        'conditional': {p['name']: p['actions'] for p in parameters if p['name'] != 'action' and p['actions']},
        'alternatives': {p['name']: p['aliases'] for p in parameters if p['name'] != 'action' and p['aliases']},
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
            found = contract(body, source, owner(source, offset))
            if found is not None:
                tools[name] = dict(found, provider=provider(source, offset), source=str(path.relative_to(ROOT)))
    return dict(sorted(tools.items()))


def render(tools: dict[str, dict]) -> str:
    """One line per action-taking tool: its contract, and either the provider the test builds or what it needs."""
    lines = [HEADER]
    for name, found in tools.items():
        parts = []
        if found['actions']:
            parts.append('actions=' + ','.join(found['actions']))
            if found['conditional']:
                parts.append('conditional=' + ';'.join(
                    f'{param}={"|".join(actions)}' for param, actions in found['conditional'].items()))
            if found['alternatives']:
                parts.append('alternatives=' + ';'.join(
                    f'{param}={"~".join(names)}' for param, names in found['alternatives'].items()))
        if found.get('unresolved'):
            parts.append(f'needs=resolve {found["unresolved"]} so the walk can see its actions')
        elif found.get('unresolved') == '':
            parts.append('needs=declare the actions this tool dispatches in allowedValues; it takes a free-form action string today')
        # The provider is named whenever the source allows it, even beside a `needs=` line: the walks cannot use it,
        # but a check that reads declarations alone (a parameter required everywhere and also limited to actions)
        # can, and dropping the name here would silently put those tools out of its reach.
        if found.get('provider'):
            parts.append('provider=' + found['provider'])
        elif found.get('unresolved') is None:
            parts.append(f'needs=declared inline in {found["source"]}; walking it needs the composite manager, which requires a Context')
        lines.append(name + ' ' + ' '.join(parts))
    return '\n'.join(lines) + '\n'


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--write', action='store_true')
    parser.add_argument('--check', action='store_true')
    args = parser.parse_args()
    tools = inventory()
    text = render(tools)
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

#!/usr/bin/env python3
"""Reject Arabic authored prose while preserving reviewed multilingual input literals and
reviewed translation resources."""
from __future__ import annotations
import hashlib
import json
from pathlib import Path
import re
import subprocess
from tool_catalog import ARABIC, inventory

ROOT = Path(__file__).resolve().parents[1]
TOKEN = re.compile(r'//[^\n]*|/\*.*?\*/|""".*?"""|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'|[^\s]', re.S)

# Translation resources are the only place Arabic display text may live. Each one is reviewed and
# fingerprinted in scripts/translation_resources.json, and must have an English base next to it.
TRANSLATION_RESOURCE = re.compile(r'app/src/main/res/values-[a-z]{2,3}(?:-r[A-Z]{2})?/strings_[a-z_]+\.xml')


def functional_literals(source: str) -> list[str]:
    result = []
    for token in TOKEN.finditer(source):
        value = token.group()
        if not ARABIC.search(value):
            continue
        if value.startswith(('//', '/*')) or not value.startswith(('"', "'")):
            raise ValueError('Arabic prose/comment outside a reviewed input literal')
        result.append(value)
    return sorted(set(result))


def fingerprint(literals: list[str]) -> str:
    return hashlib.sha256('\n'.join(literals).encode()).hexdigest()


def resource_entries(path: Path) -> dict[str, str]:
    return dict(re.findall(r'<string name="([^"]+)">(.*?)</string>', path.read_text(), re.S))


def format_arguments(value: str) -> list[str]:
    return sorted(re.findall(r'%(\d+)\$[sd]', value))


def main() -> None:
    reviewed = json.loads((ROOT / 'scripts/multilingual_input_literals.json').read_text())
    translations_path = ROOT / 'scripts/translation_resources.json'
    translations = json.loads(translations_path.read_text()) if translations_path.is_file() else {}
    paths = subprocess.check_output(['git', 'ls-files', '-z', '--cached', '--others', '--exclude-standard'], cwd=ROOT).decode().split('\0')
    failures = []
    seen = set()
    for name in sorted(set(paths) - {''}):
        path = ROOT / name
        if not path.is_file():
            continue
        if name == 'docs/OMNI_PRODUCT_KNOWLEDGE.md':
            # Reviewed product FAQ translations only; normal authored UI/docs remain English.
            from build_product_knowledge import records
            try:
                records()
            except ValueError as error:
                failures.append(f'{name}: {error}')
        elif path.suffix in {'.md', '.xml', '.toml', '.kts', '.pro'}:
            if ARABIC.search(path.read_text()):
                if TRANSLATION_RESOURCE.fullmatch(name):
                    base = re.sub(r'values-[a-z]{2,3}(?:-r[A-Z]{2})?', 'values', name, count=1)
                    if not (ROOT / base).is_file():
                        failures.append(f'{name}: translation without an English base at {base}')
                    elif (translations.get(name) or {}).get('sha256') != hashlib.sha256(path.read_bytes()).hexdigest():
                        failures.append(f'{name}: translation resource changed without review')
                    else:
                        # A translated key that drops a format argument crashes at runtime instead of
                        # rendering, so the copy is checked against the English base it mirrors.
                        base_entries = resource_entries(ROOT / base)
                        translated = resource_entries(path)
                        for key in sorted(base_entries.keys() - translated.keys()):
                            failures.append(f'{name}: {key} has no translation')
                        for key in sorted(translated.keys() - base_entries.keys()):
                            failures.append(f'{name}: {key} has no English base')
                        for key in sorted(base_entries.keys() & translated.keys()):
                            if format_arguments(base_entries[key]) != format_arguments(translated[key]):
                                failures.append(f'{name}: {key} format arguments differ from {base}')
                else:
                    failures.append(f'{name}: authored prose/resources must be English')
        elif path.suffix == '.kt' and ('/src/main/' in name or name in reviewed):
            try:
                literals = functional_literals(path.read_text())
            except ValueError as error:
                failures.append(f'{name}: {error}')
                continue
            if literals:
                seen.add(name)
                if name not in reviewed or fingerprint(literals) != reviewed[name]['sha256']:
                    failures.append(f'{name}: unexpected non-English literal; review input matching versus display prose')
    for name in reviewed.keys() - seen:
        failures.append(f'{name}: reviewed multilingual literals changed or disappeared')
    data = inventory()  # Also checks English tool/parameter metadata in registered providers.
    expected = __import__('tool_catalog').markdown(data).strip()
    if (ROOT / 'docs/TOOL_AND_SKILL_CATALOG.md').read_text().strip() != expected:
        failures.append('Regenerate docs/TOOL_AND_SKILL_CATALOG.md with scripts/tool_catalog.py --format markdown')
    if failures:
        raise SystemExit('\n'.join(failures))
    print(f"English prose/resources/metadata validated; preserved input literals in {len(seen)} files, "
          f"{data['declared_local_tools']} local definitions and {data['bundled_skills']} bundled skills.")


if __name__ == '__main__':
    main()

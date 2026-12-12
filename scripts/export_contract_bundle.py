"""Reproduce the two fitted teacher networks and the v2 lookup table for Android."""
import argparse
import json
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
DEST = ROOT / 'neural-core/checkpoints/contract-retention-v2'


def compact(source):
    # Keep floats and split methods exactly as exported. Group assignments to limit diff size.
    def group(match):
        rows = match.group().strip().splitlines()
        values = [row.strip().replace(" = ", "=") for row in rows]
        return ''.join('    ' + ' '.join(values[i:i+5]) + '\n' for i in range(0, len(values), 5))
    return re.sub(r'(?:    values\[\d+\] = [^;]+;\n)+', group, source)


def dictionary(path):
    lines = path.read_text(encoding='utf-8').splitlines()
    if len(lines) > 1024 or len(lines) != len(set(lines)):
        raise ValueError("Invalid retention dictionary")
    return ('import java.lang.String;\n'
            'public final class TrainedContractDictionary {\n'
            '  private TrainedContractDictionary() {}\n'
            '  public static String[] entries() { return new String[] {\n'
            + ''.join('    ' + json.dumps(line, ensure_ascii=False) + ',\n' for line in lines)
            + '  }; }\n}\n')


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('classes', type=Path)
    parser.add_argument('--write', action='store_true')
    args = parser.parse_args()
    outputs = {name: compact((args.classes / name).read_text(encoding='utf-8'))
               for name in ('TrainedTextIntentCheckpoint.java', 'TrainedRefusalGateCheckpoint.java')}
    outputs['TrainedContractDictionary.java'] = dictionary(ROOT / 'build/contract-intents/retention-v2.tsv')
    if args.write:
        DEST.mkdir(parents=True, exist_ok=True)
    for name, data in outputs.items():
        if args.write:
            (DEST / name).write_text(data, encoding='utf-8')
        elif (DEST / name).read_text(encoding='utf-8') != data:
            raise SystemExit('Bundled contract drift: ' + name)
    print('Contract teacher networks and retention dictionary verified.')


if __name__ == '__main__':
    main()

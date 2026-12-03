#!/usr/bin/env python3
"""Evaluation-only contrast pairs for the production context-inspection route."""

import csv
import re
import subprocess
import tempfile
import unicodedata
from collections import Counter, defaultdict
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
FIXTURES = ROOT / "neural-core" / "fixtures"
HOLDOUT = FIXTURES / "context-inspection" / "family-holdout.tsv"
TRAINING_INPUTS = (
    "context-inspection/examples.tsv",
    "context-inspection/contrast-training.tsv",
    "text-intents.tsv",
    "massive-refusal/corpus.tsv",
)
LOCALES = ("en", "arz")


def rows(path):
    with path.open(encoding="utf-8", newline="") as stream:
        return list(csv.DictReader(stream, delimiter="\t"))


def normalize(text):
    text = unicodedata.normalize("NFKC", text).casefold()
    text = text.translate(str.maketrans("أإآٱىة", "اااايه"))
    text = "".join(char for char in text
                   if not unicodedata.category(char).startswith("M") and char != "ـ")
    return " ".join(re.findall(r"[^\W_]+", text))


def validated_holdout():
    existing = {
        normalize(row["text"])
        for name in TRAINING_INPUTS
        for row in rows(FIXTURES / name)
    }
    groups, seen = defaultdict(Counter), set()
    cases = rows(HOLDOUT)
    for row in cases:
        family, locale, label, text = (row[key] for key in ("family", "locale", "label", "text"))
        key = normalize(text)
        if (not re.fullmatch(r"[a-z][a-z0-9-]*", family) or locale not in LOCALES
                or label not in ("0", "1") or not key or key in seen or key in existing):
            raise ValueError(f"Invalid, duplicate, or overlapping case in {family}/{locale}")
        seen.add(key)
        groups[family][(locale, label)] += 1
    expected = Counter((locale, label) for locale in LOCALES for label in ("0", "1"))
    if not groups or any(group != expected for group in groups.values()):
        raise ValueError("Each family needs one positive and one negative in each language")
    return cases, groups


def main():
    cases, families = validated_holdout()
    with tempfile.TemporaryDirectory(prefix="omni-inspection-holdout-") as tmp:
        fixture = Path(tmp) / "evaluation.tsv"
        with fixture.open("w", encoding="utf-8", newline="") as stream:
            writer = csv.writer(stream, delimiter="\t", lineterminator="\n")
            writer.writerow(("split", "label", "text"))
            for row in cases:
                writer.writerow((row["family"] + "|" + row["locale"], row["label"], row["text"]))
        result = subprocess.run(
            ["bash", str(ROOT / "scripts" / "evaluate_context_inspection.sh"), str(fixture)],
            cwd=ROOT, check=True, stdout=subprocess.PIPE, encoding="utf-8",
        )
    groups = {
        (family, locale): tuple(map(int, (tp, fn, fp, tn)))
        for family, locale, tp, fn, fp, tn in re.findall(
            r"^([\w-]+)\|(en|arz) TP=(\d+) FN=(\d+) FP=(\d+) TN=(\d+)$",
            result.stdout, re.MULTILINE,
        )
    }
    if set(groups) != {(family, locale) for family in families for locale in LOCALES}:
        raise ValueError("Production evaluator returned incomplete family results")
    if any(tp + fn != 1 or fp + tn != 1 for tp, fn, fp, tn in groups.values()):
        raise ValueError("Production evaluator did not score one positive and one negative per pair")
    print(f"Evaluation-only: {len(cases)} cases, {len(families)} families; no normalized fixture overlap")
    for locale in (*LOCALES, "overall"):
        selected = [v for (_, language), v in groups.items() if locale in (language, "overall")]
        tp, fn, fp, tn = map(sum, zip(*selected))
        exact = sum(group == (1, 0, 0, 1) for group in selected)
        print(f"{locale}: TP={tp} FN={fn} FP={fp} TN={tn} correct={tp+tn}/{sum((tp,fn,fp,tn))}"
              f" exact_pairs={exact}/{len(selected)}")
    all_exact = sum(all(groups[family, locale] == (1, 0, 0, 1) for locale in LOCALES)
                    for family in families)
    print(f"Bilingual exact families: {all_exact}/{len(families)}")
    for family in sorted(families):
        failures = [f"{locale}:{'FN' if fn else ''}{'+' if fn and fp else ''}{'FP' if fp else ''}"
                    for locale in LOCALES
                    for _, fn, fp, _ in [groups[family, locale]] if fn or fp]
        if failures:
            print(f"  {family}: {', '.join(failures)}")


if __name__ == "__main__":
    main()

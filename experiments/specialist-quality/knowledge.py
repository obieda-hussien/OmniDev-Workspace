"""Calibrate recovery of previously declined FAQ matches on the development split."""
import csv
import sys
from pathlib import Path
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.svm import LinearSVC
from sklearn.ensemble import ExtraTreesClassifier

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
from fit_topic_rerank import read_rows


def features(row):
    values = [row.proposed, len(row.hits)]
    for i in range(3):
        if i < len(row.hits):
            hit = row.hits[i]
            values.extend([hit.retrieval, hit.coverage, hit.probability])
        else:
            values.extend([0., 0., 0.])
    return values


def correct(row):
    return bool(row.hits and row.hits[0].topic in row.labels)


def main(path):
    all_rows = read_rows(path)
    fixtures = Path(__file__).resolve().parents[2] / "neural-core/fixtures"
    texts = {}
    for file in sorted(fixtures.rglob("*.tsv")):
        with file.open() as stream:
            for entry in csv.DictReader(stream, delimiter="\t"):
                text = entry.get("query") or entry.get("text")
                if text and entry.get("id"):
                    texts[entry["id"]] = text
    with (fixtures / "topic-rerank-v11/pairs.tsv").open() as stream:
        for entry in csv.DictReader(stream, delimiter="\t"):
            for lang in ("en", "ar", "mixed"):
                texts[f"rerank11-{entry['topic']}-{entry['label']}-{lang}"] = entry[lang]
    training = [r for r in all_rows if r.split == "train" and len(r.labels) <= 1]
    vectorizer = TfidfVectorizer(analyzer="char_wb", ngram_range=(2,5), sublinear_tf=True)
    x = vectorizer.fit_transform([texts[r.id] for r in training])
    topics = LinearSVC(C=2, random_state=713).fit(x, [next(iter(r.labels), "NONE") for r in training])
    rows = [r for r in all_rows if r.hits and not r.accepted]
    train = [r for r in rows if r.split == "train"]
    dev = [r for r in rows if r.split == "development"]
    model = ExtraTreesClassifier(n_estimators=160, min_samples_leaf=3, random_state=712)
    model.fit([features(r) for r in train], [correct(r) for r in train])
    def scores(batch):
        confidence = model.predict_proba([features(r) for r in batch])[:, 1]
        logits = topics.decision_function(vectorizer.transform([texts[r.id] for r in batch]))
        for i, row in enumerate(batch):
            best = logits[i].argsort()[-2:]
            if topics.classes_[best[-1]] != row.hits[0].topic:
                confidence[i] = 0.
            else:
                confidence[i] *= min(1., max(0., logits[i,best[-1]] - logits[i,best[0]]))
        return confidence
    cutoff = max(scores(dev)[[not correct(r) for r in dev]], default=0.)
    for split in sorted({r.split for r in rows} - {"train"}):
        batch = [r for r in rows if r.split == split]
        recovered = [r for r, score in zip(batch, scores(batch)) if score > cutoff]
        print(split, "additional correct/wrong", sum(map(correct, recovered)),
              sum(not correct(r) for r in recovered))


if __name__ == "__main__":
    main(Path(sys.argv[1]))

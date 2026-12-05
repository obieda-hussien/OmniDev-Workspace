"""Calibrate recovery of previously declined FAQ matches on the development split."""
import sys
from pathlib import Path
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.svm import LinearSVC
from sklearn.ensemble import ExtraTreesClassifier
from sklearn.linear_model import LogisticRegression
from sklearn.preprocessing import StandardScaler
from sklearn.pipeline import make_pipeline

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
from fit_topic_rerank import read_rows
from fit_lexical_rescue import source_rows


def features(row):
    values = [row.proposed, len(row.hits)]
    for i in range(3):
        if i < len(row.hits):
            hit = row.hits[i]
            values.extend([hit.retrieval, hit.coverage])
        else:
            values.extend([0., 0.])
    return values


def correct(row):
    return bool(row.hits and row.hits[0].topic in row.labels)


def main(path):
    all_rows = read_rows(path)
    if not {"paired13-train", "paired13-dev", "fresh14"} <= {r.split for r in all_rows}:
        raise ValueError("Use the lexical-rescue-v14 feature export with the designated contrast splits")
    texts, _ = source_rows()
    training = [r for r in all_rows if r.split in {"train", "paired13-train"} and len(r.labels) <= 1]
    vectorizer = TfidfVectorizer(analyzer="char_wb", ngram_range=(2,5), sublinear_tf=True)
    x = vectorizer.fit_transform([texts[r.id] for r in training])
    topics = LinearSVC(C=2, random_state=713).fit(x, [next(iter(r.labels), "NONE") for r in training])
    rows = [r for r in all_rows if r.hits and not r.accepted]
    train = [r for r in rows if r.split in {"train", "paired13-train"}]
    dev = [r for r in rows if r.split in {"development", "paired13-dev"}]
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
    def support_features(r):
        a = r.hits[0]
        b = r.hits[1] if len(r.hits) > 1 else None
        return [a.retrieval, a.coverage, a.probability,
                a.retrieval - (b.retrieval if b else 0.),
                a.coverage - (b.coverage if b else 0.),
                a.probability - (b.probability if b else 0.), a.coverage * a.probability]

    accepted = [r for r in all_rows if r.accepted]
    fitted = [r for r in accepted if r.split in {"train", "paired13-train"}]
    verifier = make_pipeline(StandardScaler(), LogisticRegression(C=.05, class_weight="balanced"))
    verifier.fit([support_features(r) for r in fitted], [correct(r) for r in fitted])
    good = [r for r in accepted if r.split in {"development", "paired13-dev"} and correct(r)]
    floor = min(verifier.decision_function([support_features(r) for r in good]))
    for split in sorted({r.split for r in rows} - {"train", "paired13-train"}):
        batch = [r for r in rows if r.split == split]
        recovered = [r for r, score in zip(batch, scores(batch)) if score > cutoff]
        previous = [r for r in accepted if r.split == split]
        removed = []
        if previous:
            confidence = verifier.decision_function([support_features(r) for r in previous])
            removed = [r for r, score in zip(previous, confidence) if score < floor]
        gain = sum(map(correct, recovered)) - sum(map(correct, removed))
        errors = sum(not correct(r) for r in recovered) - sum(not correct(r) for r in removed)
        print(split, "net correct/wrong answers", gain, errors,
              "rescued right/wrong", sum(map(correct, recovered)), sum(not correct(r) for r in recovered),
              "vetoed right/wrong", sum(map(correct, removed)), sum(not correct(r) for r in removed))


if __name__ == "__main__":
    main(Path(sys.argv[1]))

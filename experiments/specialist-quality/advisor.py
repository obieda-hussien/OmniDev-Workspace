"""Compare read-only fallback with the checked-in INT8 advisor on the same queries."""
import csv
import gzip
import struct
import sys
from pathlib import Path
import numpy as np
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.svm import LinearSVC

lab = Path(__file__).resolve().parents[2] / "neural-core/experiments/compact-encoder"
sys.path.insert(0, str(lab))
from tool_advisor import Advisor, TextEncoder, catalog, examples, ranking


def rows(filename):
    with (lab / filename).open() as stream:
        return list(csv.DictReader(stream, delimiter="\t"))


def main():
    cards = catalog()
    current = Advisor(TextEncoder(), cards, lab / "tool-advisor.npz")
    read = {"git_manager/status", "git_manager/log", "git_manager/diff", "task_manager/list",
            "search_messages", "list_chat_sessions", "clipboard/read"}
    train = examples(cards, "train")
    train.extend((t, r["key"]) for r in rows("tool-advisor-extra.tsv") for t in r["examples"].split("|"))
    dev = examples(cards, "calibration")
    cohorts = {"test": examples(cards, "test")}
    for split in ["fresh", "contrast"]:
        cohorts[split] = [(r["text"], r["expected"]) for r in rows(f"tool-advisor-{split}.tsv")]
    excluded = {t.casefold().strip() for t, _ in dev + sum(cohorts.values(), [])}
    train = [(t,k) for t,k in train if t.strip().casefold() not in excluded]
    vec = TfidfVectorizer(analyzer="char_wb", ngram_range=(2,5), sublinear_tf=True)
    X = vec.fit_transform([t for t,_ in train])
    svm = LinearSVC(C=2, random_state=711).fit(X,[k for _,k in train])
    def predict(text):
        old, gap = ranking(current.score(text))
        label = current.labels[old]
        baseline = label if gap > current.threshold and label != "NO_TOOL" else "DEFER"
        x = vec.transform([text])
        logits = svm.decision_function(x)[0]
        top = np.argsort(logits)[-2:]
        key = svm.classes_[top[-1]]
        nearest = train[int((x @ X.T).toarray().argmax())][1]
        evidence = logits[top[-1]]-logits[top[0]] if key == nearest == label and key in read else -np.inf
        return baseline, key, evidence
    wrong = [score for text, truth in dev for before, key, score in [predict(text)]
             if before == "DEFER" and key != truth]
    cutoff = max([0.] + wrong)
    if len(sys.argv) > 1:
        def write_string(stream, value):
            raw = value.encode("utf-8")
            stream.write(struct.pack(">I", len(raw)) + raw)
        with open(sys.argv[1], "wb") as raw, gzip.GzipFile(fileobj=raw, filename="", mode="wb", mtime=0) as f:
            labels = svm.classes_.tolist()
            f.write(b"ORA1" + struct.pack(">IIIf", len(labels), X.shape[1], X.shape[0], cutoff))
            for name,bias in zip(labels,svm.intercept_):
                write_string(f,name)
                f.write(struct.pack(">f?",bias,name in read))
            for idx,term in enumerate(vec.get_feature_names_out()):
                write_string(f,term)
                f.write(struct.pack(">f",vec.idf_[idx]))
                f.write(svm.coef_[:,idx].astype(">f4").tobytes())
            for i,(_,label) in enumerate(train):
                row = X.getrow(i)
                f.write(struct.pack(">II",labels.index(label),row.nnz))
                for idx,value in zip(row.indices,row.data):
                    f.write(struct.pack(">If",idx,value))
    for split, batch in cohorts.items():
        gains = errors = right_before = right_after = 0
        for text, truth in batch:
            before,key,score = predict(text)
            truth = "DEFER" if truth == "NO_TOOL" else truth
            after = key if before == "DEFER" and score > cutoff else before
            right_before += before == truth
            right_after += after == truth
            gains += before != after and after == truth
            errors += before != after and after != truth
        print(split, len(batch), right_before, right_after, "additional correct/wrong", gains, errors)
if __name__ == "__main__":
    main()

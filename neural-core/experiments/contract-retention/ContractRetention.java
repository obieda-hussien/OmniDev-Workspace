package com.omnidev.workspace.domain.neural;

import com.omnidev.workspace.domain.neural.PublicRefusalCorpus.Row;
import com.omnidev.workspace.domain.neural.TinyDecisionModel.Decision;
import java.nio.file.*;
import java.util.*;

/** Host experiment. Fit a small domain dictionary and a lexical veto. The network stays frozen. */
public final class ContractRetention {
  private static final Path ROOT = Paths.get("neural-core/experiments/contract-retention");
  private static final double STRICT = .99;
  private final UtilityExpertDecisionModel expert;
  private final Set<String> topics, context;
  private final Map<String, String> domain = new TreeMap<>();

  private static Set<String> words(String text) {
    return new HashSet<>(Arrays.asList(BilingualTextEncoder.normalize(text).split("[^\\p{L}\\p{N}]+")));
  }

  private static Set<String> vocabulary(String file) throws Exception {
    Set<String> out = new TreeSet<>();
    for (String line : Files.readAllLines(ROOT.resolve(file))) out.addAll(words(line));
    out.remove("");
    if (out.isEmpty() || out.size() > 256) throw new IllegalArgumentException("Invalid vocabulary");
    return out;
  }

  private ContractRetention(UtilityExpertDecisionModel expert, List<Row> fit) throws Exception {
    this.expert = expert;
    context = vocabulary("context.txt");
    topics = vocabulary("topics.txt");
    Map<String, Map<String, Set<String>>> support = new TreeMap<>();
    // Remove ambiguous cues seen in any supported fitting or validation question.
    for (Row row : fit) {
      if (!Arrays.asList("train", "development", "calibration").contains(row.split))
        throw new IllegalArgumentException("Evaluation leakage");
      if (row.label != 0) continue;
      Set<String> tokens = words(row.text);
      topics.removeAll(tokens);
      if (!row.split.equals("train")) continue;
      for (String token : tokens) {
        if (token.length() < 3) continue;
        support.computeIfAbsent(token, key -> new TreeMap<>())
            .computeIfAbsent(row.expected, key -> new HashSet<>()).add(row.group);
      }
    }
    // Translations of the same scenario count once. Ignore multi-domain tokens.
    for (Map.Entry<String, Map<String, Set<String>>> entry : support.entrySet()) {
      Map<String, Set<String>> counts = entry.getValue();
      if (counts.size() == 1 && counts.values().iterator().next().size() >= 3)
        domain.put(entry.getKey(), counts.keySet().iterator().next());
    }
    if (topics.isEmpty()) throw new IllegalStateException("Empty topic vocabulary");
  }

  Decision classify(String text) {
    UtilityExpertDecisionModel.Review review = expert.review(text, .6, .15);
    Decision prior = review.before, proposal = review.proposed;
    if (prior.status == TinyDecisionModel.Status.ABSTAIN || review.rawExpert == null) return prior;
    if (proposal.status == TinyDecisionModel.Status.CHOICE && !proposal.choice.equals(prior.choice))
      return proposal;
    if (proposal.status == TinyDecisionModel.Status.ABSTAIN && review.rawExpert.probability >= STRICT)
      return proposal;
    Set<String> tokens = words(text);
    Set<String> votes = new HashSet<>();
    for (String token : tokens) if (domain.containsKey(token)) votes.add(domain.get(token));
    // A supported request may mention an unrelated service as its subject.
    // A topic keyword alone must not overrule matching domain evidence.
    if (votes.size() == 1 && votes.contains(prior.choice)) return prior;
    if (!Collections.disjoint(tokens, topics) && Collections.disjoint(tokens, context))
      return prior.asAbstention();
    if (votes.size() != 1) return prior;
    // An independent matching domain can corroborate a neural correction.
    // Conflicts without sufficient confidence go to review.
    Decision raw = review.rawExpert;
    if (votes.contains(raw.choice) && raw.probability >= .6 && raw.margin > .15) return raw;
    return prior.asAbstention();
  }

  private static final class Stats {
    int known, negative, correct, errors, refused, losses;
    void count(Row row, Decision teacher, Decision result) {
      if (teacher.status == TinyDecisionModel.Status.ABSTAIN && result.status != teacher.status)
        throw new AssertionError("Upgraded an abstention");
      if (row.label == 0) known++;
      else negative++;
      if (result.status == TinyDecisionModel.Status.CHOICE) {
        if (row.expected.equals(result.choice)) correct++;
        else errors++;
      } else if (row.label == 1) refused++;
      if (row.expected.equals(teacher.choice) && !row.expected.equals(result.choice)) losses++;
    }

    public String toString() {
      return correct + "/" + known + " correct, " + refused + "/" + negative
          + " refused, " + errors + " accepted errors, " + losses + " teacher losses";
    }
  }

  private Stats evaluate(String name, List<Row> rows, ContractRetention dense) {
    Stats teacher = new Stats(), baseline = new Stats(), candidate = new Stats();
    for (Row row : rows) {
      UtilityExpertDecisionModel.Review review = expert.review(row.text, .6, .15);
      Decision prior = review.before, original = expert.classify(row.text, .6, .15);
      Decision next = classify(row.text), other = dense.classify(row.text);
      if (!Objects.equals(review.proposed.choice, original.choice)
          || !Objects.equals(other.choice, next.choice) || other.status != next.status
          || !Arrays.equals(next.probabilitiesCopy(), other.probabilitiesCopy()))
        throw new AssertionError("Runtime parity failure");
      teacher.count(row, prior, prior);
      baseline.count(row, prior, original);
      candidate.count(row, prior, next);
    }
    System.out.println(name + " teacher " + teacher);
    System.out.println(name + " v1      " + baseline);
    System.out.println(name + " v2      " + candidate);
    return candidate;
  }

  private List<String> export() {
    List<String> artifact = new ArrayList<>();
    artifact.add("runtime\t" + expert.checkpointFingerprint());
    artifact.add("strict\t" + STRICT);
    for (String topic : topics) artifact.add("topic\t" + topic);
    for (String word : context) artifact.add("context\t" + word);
    domain.forEach((token, label) -> artifact.add(label + "\t" + token));
    return artifact;
  }

  public static void main(String[] args) throws Exception {
    ContractIntentCheckpointSmoke.Loaded checkpoint = new ContractIntentCheckpointSmoke.Loaded();
    List<Row> fit = ResidualAdapterExperiment.rows();
    fit.removeIf(r -> !Arrays.asList("train", "development", "calibration").contains(r.split));
    for (String part : Arrays.asList("train", "development", "calibration"))
      fit.addAll(ContractIntentCorpus.load(part));
    ContractRetention sparse = new ContractRetention(checkpoint.model(true), fit);
    ContractRetention dense = new ContractRetention(checkpoint.model(false), fit);
    if (!checkpoint.fingerprint.equals(sparse.expert.checkpointFingerprint()))
      throw new AssertionError("Checkpoint mismatch");
    System.out.println("Frozen network " + checkpoint.fingerprint + ", cues " + sparse.topics.size() + ", domain tokens " + sparse.domain.size());
    Path out = Paths.get("build/contract-intents/retention-v2.tsv");
    Files.createDirectories(out.getParent());
    Files.write(out, sparse.export());
    if (!Files.readAllLines(out).equals(dense.export())) throw new AssertionError("Dictionary drift");
    Stats fitting = sparse.evaluate("fit", fit, dense);
    List<Row> old = ExpertTrustExperiment.observed();
    old.addAll(ExpertTrustExperiment.fresh());
    old.removeIf(r -> !r.split.equals("test") && !r.split.equals("regression"));
    if (old.size() != 1542) throw new AssertionError("Unexpected old evaluation");
    Stats prior = sparse.evaluate("observed", old, dense);
    List<Row> authored = ContractIntentCorpus.load("test");
    Stats contract = sparse.evaluate("authored", authored, dense);
    if (fitting.losses + prior.losses + contract.losses != 0
        || prior.correct < 276 || prior.refused < 817 || prior.errors > 340
        || contract.correct < 15 || contract.refused < 3 || contract.errors > 9)
      throw new AssertionError("Regression on previously observed data");

    Set<String> seen = new HashSet<>();
    for (List<Row> partition : Arrays.asList(fit, old, authored))
      for (Row row : partition) seen.add(identity(row.text));
    evaluateFile("audit", 48, sparse, dense, seen);
    evaluateFile("holdout", 60, sparse, dense, seen);
    evaluateFile("boundary", 36, sparse, dense, seen);
  }

  private static void evaluateFile(String name, int size, ContractRetention sparse,
      ContractRetention dense, Set<String> seen) throws Exception {
    List<Row> audit = new ArrayList<>();
    Set<String> groups = new HashSet<>();
    String[] languages = {"en", "ar", "mixed"};
    for (String line : Files.readAllLines(ROOT.resolve(name + ".tsv"))) {
      String[] fields = line.split("\t", -1);
      if (fields.length != 5 || !groups.add(fields[0])
          || !Arrays.asList("repository", "device", "build", "knowledge", "chat", "-").contains(fields[1]))
        throw new AssertionError("Invalid audit group");
      for (int i = 0; i < languages.length; i++) {
        String text = fields[i + 2];
        if (identity(text).isEmpty() || !seen.add(identity(text))) throw new AssertionError("Audit overlap");
        audit.add(new Row("test", fields[0], languages[i], fields[1], "audit", text));
      }
    }
    if (audit.size() != size) throw new AssertionError("Incomplete audit");
    Stats result = sparse.evaluate(name, audit, dense);
    if (!name.equals("boundary") && result.losses != 0) throw new AssertionError("Lost prior choices");
    for (String language : languages) {
      List<Row> subset = new ArrayList<>(audit);
      subset.removeIf(r -> !language.equals(r.language));
      sparse.evaluate(name + "-" + language, subset, dense);
    }
  }

  private static String identity(String text) {
    return BilingualTextEncoder.normalize(text).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
  }
}

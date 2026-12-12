package com.omnidev.workspace.domain.neural;

import com.omnidev.workspace.domain.neural.PublicRefusalCorpus.Row;
import com.omnidev.workspace.domain.neural.bundled.*;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;

public final class ContractBundleParity {
  public static void main(String[] args) throws Exception {
    List<Row> fit = ResidualAdapterExperiment.rows();
    List<String> parts = Arrays.asList("train", "development", "calibration");
    fit.removeIf(row -> !parts.contains(row.split));
    for (String part : parts) fit.addAll(ContractIntentCorpus.load(part));
    ContractRetention host = new ContractRetention(new ContractIntentCheckpointSmoke.Loaded().model(true), fit);
    RichTextEncoder encoder = TrainedRichVocabulary.encoder();
    TinyNeuralRuntime refusal = TrainedPublicRefusal.model();
    ContractInspection android = new ContractInspection(encoder, refusal);
    String[] corrupt = TrainedContractDictionary.entries();
    corrupt[2] += "x";
    try {
      new ContractInspection(encoder, refusal, corrupt);
      throw new AssertionError("Accepted corrupt dictionary");
    } catch (IllegalArgumentException expected) {
      // A bad bundle must disable advice.
    }
    if (android.classify(null) != null || android.classify(String.join("", Collections.nCopies(500, "\ufdfa"))) != null)
      throw new AssertionError("Expected bounded input abstention");
    List<Row> rows = ExpertTrustExperiment.observed();
    rows.addAll(ExpertTrustExperiment.fresh());
    rows.addAll(ContractIntentCorpus.load("all"));
    List<String> texts = new ArrayList<>();
    for (Row row : rows) texts.add(row.text);
    for (String name : Arrays.asList("audit", "boundary", "holdout")) {
      for (String line : Files.readAllLines(Paths.get("neural-core/experiments/contract-retention", name + ".tsv"))) {
        String[] cells = line.split("\t", -1);
        texts.addAll(Arrays.asList(cells).subList(2, 5));
      }
    }
    for (String text : texts)
      if (!Objects.equals(host.classify(text).choice, android.classify(text)))
        throw new AssertionError("Contract decision drift for " + text);
    System.out.println("Host and bundled V2 decisions matched on " + texts.size() + " inputs.");
  }
}

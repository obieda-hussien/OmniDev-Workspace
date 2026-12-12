package com.omnidev.workspace.domain.neural;

import com.omnidev.workspace.domain.neural.bundled.*;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** On-device v2 advice for explicit inspection requests. Never authorizes a tool. */
public final class ContractInspection {
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final String SHA = "c8054c665fe678e59fc18d341a02775fc4071184a8d697fcc29f66b00b138855";
    private final Map<String, String> domains = new HashMap<>();
    private final java.util.Set<String> topics = new java.util.HashSet<>();
    private final java.util.Set<String> context = new java.util.HashSet<>();
    private final UtilityExpertDecisionModel expert;

    public ContractInspection(RichTextEncoder encoder, TinyNeuralRuntime refusal) {
        this(encoder, refusal, TrainedContractDictionary.entries());
    }

    ContractInspection(RichTextEncoder encoder, TinyNeuralRuntime refusal, String[] dictionary) {
        StringBuilder encoded = new StringBuilder();
        for (String line : dictionary) encoded.append(line).append('\n');
        if (!SHA.equals(digest(encoded.toString())) || !encoder.fingerprint().equals(TrainedContractExpert.VOCABULARY_SHA256)
                || !encoder.fingerprint().equals(TrainedPublicRefusal.VOCABULARY_SHA256))
            throw new IllegalArgumentException("Mismatched inspection dictionary");
        GatedTextIntentModel prior = new GatedTextIntentModel(
                TrainedTextIntentCheckpoint.model().withSparseInput(), TrainedTextIntentCheckpoint.labels(),
                TrainedTextIntentCheckpoint.TEMPERATURE, TrainedRefusalGateCheckpoint.model().withSparseInput(),
                TrainedRefusalGateCheckpoint.TEMPERATURE, TrainedRefusalGateCheckpoint.CUTOFF, BilingualTextEncoder.VERSION);
        RichIntentRefusalModel teacher = new RichIntentRefusalModel(prior, encoder,
                TrainedRichPresence.model().withSparseInput(), TrainedRichVocabulary.THRESHOLD,
                TrainedRichVocabulary.REQUIRE_MATCH, RichTextEncoder.VERSION,
                TrainedRichPresence.VOCABULARY_SHA256, refusal, TrainedPublicRefusal.CUTOFF);
        expert = new UtilityExpertDecisionModel(teacher, encoder, TrainedContractExpert.model().withSparseInput(),
                TrainedContractExpert.TEMPERATURE, TrainedContractExpert.reject(), TrainedContractExpert.change(),
                TrainedContractExpert.support(), TrainedContractExpert.VOCABULARY_SHA256);
        if (!dictionary[0].equals("runtime\t" + expert.checkpointFingerprint()) || !dictionary[1].equals("strict\t0.99"))
            throw new IllegalArgumentException("Mismatched inspection weights");
        for (int i = 2; i < dictionary.length; i++) {
            int tab = dictionary[i].indexOf('\t');
            String field = dictionary[i].substring(0, tab), token = dictionary[i].substring(tab + 1);
            if (field.equals("topic")) topics.add(token);
            else if (field.equals("context")) context.add(token);
            else domains.put(token, field);
        }
    }

    private static String digest(String data) {
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(data.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(64);
            for (byte b : hash) out.append(Character.forDigit((b >>> 4) & 15, 16))
                    .append(Character.forDigit(b & 15, 16));
            return out.toString();
        } catch (java.security.NoSuchAlgorithmException missing) {
            throw new IllegalStateException(missing);
        }
    }

    /** Null is an abstention. Keep the same decision order as the host experiment. */
    public String classify(String input) {
        if (input == null || input.isEmpty() || input.length() > BilingualTextEncoder.MAX_CHARS) return null;
        UtilityExpertDecisionModel.Review review;
        try {
            review = expert.review(input, .6, .15);
        } catch (IllegalArgumentException expandedBeyondLimit) {
            return null;
        }
        String prior = review.before.choice, proposal = review.proposed.choice;
        TinyDecisionModel.Decision raw = review.rawExpert;
        if (prior == null || raw == null) return prior;
        if (proposal != null && !prior.equals(proposal)) return proposal;
        if (proposal == null && raw.probability >= .99) return null;
        String vote = null;
        boolean ambiguous = false, topic = false, scoped = false;
        Matcher matcher = WORD.matcher(BilingualTextEncoder.normalize(input));
        while (matcher.find()) {
            String word = matcher.group();
            topic |= topics.contains(word);
            scoped |= context.contains(word);
            String label = domains.get(word);
            if (label == null) continue;
            if (vote != null && !vote.equals(label)) ambiguous = true;
            vote = label;
        }
        if (!ambiguous && prior.equals(vote)) return prior;
        if (topic && !scoped) return null;
        if (ambiguous || vote == null) return prior;
        return vote.equals(raw.choice) && raw.probability >= .6 && raw.margin > .15 ? raw.choice : null;
    }
}

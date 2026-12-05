package com.omnidev.workspace.domain.history;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

public final class TfidfHead {
    private final boolean binary;
    private final String[] labels;
    private final double[] biases;
    private final double cutoff;
    private final Map<String, Integer> terms;
    private final double[] idf;
    private final double[] weights;

    public static TfidfHead load(InputStream source) throws IOException {
        try (InputStream raw = source;
             DataInputStream data = new DataInputStream(new GZIPInputStream(raw))) {
            return new TfidfHead(data);
        }
    }

    private TfidfHead(DataInputStream input) throws IOException {
        if (input.readInt() != 0x54464931) throw new IOException("Unknown TF-IDF head");
        binary = input.readBoolean();
        int classes = input.readUnsignedShort();
        int count = input.readInt();
        if (classes < 1 || classes > 128 || count < 1 || count > 131072)
            throw new IOException("Invalid head dimensions");
        cutoff = readNumber(input);
        labels = new String[classes == 1 ? 2 : classes];
        for (int i=0; i<labels.length; i++) labels[i] = readString(input);
        biases = new double[classes];
        for (int i=0; i<classes; i++) biases[i] = readNumber(input);
        terms = new HashMap<>();
        idf = new double[count];
        weights = new double[count * classes];
        for (int i=0; i<count; i++) {
            if (terms.put(readString(input), i) != null) throw new IOException("Duplicate term");
            idf[i] = readNumber(input);
            if (idf[i] <= 0) throw new IOException("Invalid inverse document frequency");
            for (int cls=0; cls<classes; cls++) weights[i*classes+cls] = readNumber(input);
        }
        if (input.read() != -1) throw new IOException("Trailing bytes");
    }

    private static double readNumber(DataInputStream input) throws IOException {
        double value = input.readDouble();
        if (Double.isNaN(value) || Double.isInfinite(value))
            throw new IOException("Non-finite coefficient");
        return value;
    }

    private static String readString(DataInputStream input) throws IOException {
        byte[] bytes = new byte[input.readUnsignedShort()];
        input.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static List<String> words(String input) {
        String normalized = Normalizer.normalize(input, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        String source = "أإآٱىة";
        String destination = "اااايه";
        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int index = 0; index < normalized.length();) {
            int point = normalized.codePointAt(index);
            index += Character.charCount(point);
            if (point == 'ـ' || Character.getType(point) == Character.NON_SPACING_MARK) continue;
            int mapped = source.indexOf(point);
            if (mapped >= 0) point = destination.charAt(mapped);
            int category = Character.getType(point);
            if (Character.isLetter(point) || category == Character.DECIMAL_DIGIT_NUMBER
                    || category == Character.LETTER_NUMBER || category == Character.OTHER_NUMBER || point == '_') {
                current.appendCodePoint(point);
            } else if (current.length() > 0) {
                result.add(current.toString());
                current.setLength(0);
            }
        }
        if (current.length() > 0) result.add(current.toString());
        return result;
    }

    private void add(Map<Integer, Integer> counts, String feature) {
        Integer index = terms.get(feature);
        if (index == null) return;
        Integer prior = counts.get(index);
        counts.put(index, binary || prior == null ? 1 : prior + 1);
    }

    public double[] scores(String input) {
        Map<Integer, Integer> counts = new HashMap<>();
        String previous = null;
        for (String word : words(input)) {
            add(counts, word);
            if (previous != null) add(counts, previous + " " + word);
            String padded = "^" + word + "$";
            int[] points = new int[padded.codePointCount(0, padded.length())];
            for (int i=0, offset=0; i<points.length; i++) {
                points[i] = padded.codePointAt(offset);
                offset += Character.charCount(points[i]);
            }
            for (int n=2; n<=5; n++)
                for (int i=0; i+n<=points.length; i++)
                    add(counts, "#" + new String(points, i, n));
            previous = word;
        }
        double[] result = new double[biases.length];
        double energy = 0;
        for (Map.Entry<Integer, Integer> entry : counts.entrySet()) {
            int term = entry.getKey();
            double value = (binary ? 1 : 1 + Math.log(entry.getValue())) * idf[term];
            energy += value * value;
            for (int i=0; i<result.length; i++) result[i] += value * weights[term*result.length+i];
        }
        double norm = energy == 0 ? 1 : Math.sqrt(energy);
        for (int i=0; i<result.length; i++) result[i] = result[i] / norm + biases[i];
        return result;
    }

    public String label(double[] scores) {
        if (scores.length == 1) return labels[scores[0] > cutoff ? 1 : 0];
        int best = 0;
        for (int i=1; i<scores.length; i++) if (scores[i] > scores[best]) best = i;
        return labels[best];
    }
}

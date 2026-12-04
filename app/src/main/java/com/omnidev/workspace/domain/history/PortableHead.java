package com.omnidev.workspace.domain.history;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

public final class PortableHead {
    private static final int MAGIC = 0x4f4d4831;
    private final String[] labels;
    private final int[] bias;
    private final Map<String, Integer> dictionary;
    private final short[] weights;

    private PortableHead(DataInputStream input) throws IOException {
        if (input.readInt() != MAGIC) throw new IOException("Unrecognized head format");
        int classes = input.readUnsignedShort();
        int terms = input.readInt();
        if (classes < 2 || classes > 256 || terms < 1 || terms > 65536) {
            throw new IOException("Unsupported head dimensions");
        }
        labels = new String[classes];
        bias = new int[classes];
        dictionary = new HashMap<>();
        weights = new short[classes * terms];
        for (int i = 0; i < classes; i++) {
            labels[i] = readString(input);
            bias[i] = input.readInt();
        }
        for (int term = 0; term < terms; term++) {
            int offset = term * classes;
            String feature = readString(input);
            if (dictionary.put(feature, offset) != null) throw new IOException("Duplicate feature");
            for (int cls = 0; cls < classes; cls++) weights[offset + cls] = input.readShort();
        }
        if (input.read() != -1) throw new IOException("Unexpected trailing data");
    }

    public static PortableHead load(InputStream source) throws IOException {
        try (DataInputStream input = new DataInputStream(new GZIPInputStream(source))) {
            return new PortableHead(input);
        }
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

    public long[] scores(String input) {
        long[] result = new long[bias.length];
        for (int cls = 0; cls < bias.length; cls++) result[cls] = bias[cls];
        Set<Integer> seen = new HashSet<>();
        String previous = null;
        for (String word : words(input)) {
            accumulate(word, seen, result);
            if (previous != null) accumulate(previous + " " + word, seen, result);
            String bounded = "^" + word + "$";
            int[] padded = new int[bounded.codePointCount(0, bounded.length())];
            int offset = 0;
            for (int index = 0; index < padded.length; index++) {
                padded[index] = bounded.codePointAt(offset);
                offset += Character.charCount(padded[index]);
            }
            for (int size = 2; size <= 5; size++) {
                for (int i = 0; i + size <= padded.length; i++) {
                    accumulate("#" + new String(padded, i, size), seen, result);
                }
            }
            previous = word;
        }
        return result;
    }

    private void accumulate(String feature, Set<Integer> seen, long[] scores) {
        Integer offset = dictionary.get(feature);
        if (offset == null || !seen.add(offset)) return;
        for (int cls = 0; cls < scores.length; cls++) scores[cls] += weights[offset + cls];
    }

    public String label(long[] scores) {
        int best = 0;
        for (int cls = 1; cls < labels.length; cls++) {
            if (scores[cls] > scores[best]) best = cls;
        }
        return labels[best];
    }
}

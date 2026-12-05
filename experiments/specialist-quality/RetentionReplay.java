package com.omnidev.workspace.domain.history;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;

public final class RetentionReplay {
    public static void main(String[] args) throws Exception {
        List<String[]> events = new ArrayList<>();
        for (String line : Files.readAllLines(Paths.get(args[0]))) {
            String[] cells = line.split("\t", 3);
            if (cells[0].equals("test")) events.add(cells);
        }
        for (int budget : new int[]{500, 2000, 5000}) {
            int saved = 0, noise = 0;
            for (int seed = 0; seed < 12; seed++) {
                Random rng = new Random(1900L + seed);
                List<String> history = new ArrayList<>();
                Set<String> facts = new HashSet<>();
                for (int i = 0; i < 240; i++) {
                    String[] event = events.get(rng.nextInt(events.size()));
                    StringBuilder text = new StringBuilder(event[2]).append(" #").append(i);
                    int details = rng.nextInt(24);
                    for (int detail = 0; detail < details; detail++) text.append(" ").append(rng.nextInt(99999));
                    history.add(text.toString());
                    if (event[1].equals("keep")) facts.add(text.toString());
                }
                String digest = ContextRetention.select(history, budget);
                if (digest.length() > budget) throw new AssertionError("Budget");
                int previous = -1;
                for (String line : digest.split("\n")) {
                    int pos = history.indexOf(line);
                    if (pos <= previous) throw new AssertionError("Order or partial excerpt");
                    previous = pos;
                    if (facts.contains(line)) saved++; else noise++;
                }
            }
            System.out.printf("%d kept=%d noise=%d%n", budget, saved, noise);
        }
    }
}

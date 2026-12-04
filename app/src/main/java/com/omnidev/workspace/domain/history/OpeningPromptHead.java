package com.omnidev.workspace.domain.history;

import java.io.IOException;
import java.io.InputStream;

/** Loads the bundled first-message title model on the first history refresh that needs it. */
public final class OpeningPromptHead {
  public static final String ASSET_PATH = "omni-models/opening-prompt-title-v1.omh.gz";
  // Margin is in the quantized asset's integer score units.
  private static final long MIN_MARGIN = 33;

  @FunctionalInterface
  public interface Source {
    InputStream open() throws IOException;
  }

  private static Source pending;
  private static PortableHead model;

  private OpeningPromptHead() {}

  public static synchronized void setSource(Source source) {
    pending = source;
    model = null;
  }

  private static synchronized PortableHead model() {
    if (pending != null) {
      try (InputStream input = pending.open()) {
        model = PortableHead.load(input);
      } catch (IOException ignored) {
        // Existing lexical title generation remains available if the asset cannot be read.
      } finally {
        pending = null;
      }
    }
    return model;
  }

  static String label(String request) {
    PortableHead head = model();
    if (head == null) return null;
    long[] scores = head.scores(request);
    long best = Long.MIN_VALUE;
    long second = Long.MIN_VALUE;
    for (long score : scores) {
      if (score > best) {
        second = best;
        best = score;
      } else if (score > second) {
        second = score;
      }
    }
    return best - second >= MIN_MARGIN ? head.label(scores) : null;
  }
}

package com.omnidev.workspace.domain.history;

import java.io.IOException;
import java.io.InputStream;

/** Loads the bundled first-message title model on the first history refresh that needs it. */
public final class OpeningPromptHead {
  public static final String ASSET_PATH = "omni-models/opening-prompt-title-v1.omh.gz";
  public static final String TOPIC_ASSET_PATH = "omni-models/history-topic-v1.omh.gz";
  // Margin is in the quantized asset's integer score units.
  private static final long MIN_MARGIN = 33;

  @FunctionalInterface
  public interface Source {
    InputStream open() throws IOException;
  }

  private static final Asset title = new Asset();
  private static final Asset topic = new Asset();

  private OpeningPromptHead() {}

  private static final class Asset {
    private Source pending;
    private PortableHead model;

    synchronized void setSource(Source source) {
      pending = source;
      model = null;
    }

    synchronized PortableHead get() {
      if (pending != null) {
        try (InputStream input = pending.open()) {
          model = PortableHead.load(input);
        } catch (IOException ignored) {
          // The incumbent model handles missing or unreadable weights.
        } finally {
          pending = null;
        }
      }
      return model;
    }
  }

  public static void setSource(Source source) {
    title.setSource(source);
  }

  public static void setTopicSource(Source source) {
    topic.setSource(source);
  }

  static String topic(String request) {
    return bestLabel(topic.get(), request, 700);
  }

  static String label(String request) {
    return bestLabel(title.get(), request, MIN_MARGIN);
  }

  private static String bestLabel(PortableHead head, String request, long margin) {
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
    return best - second >= margin ? head.label(scores) : null;
  }
}

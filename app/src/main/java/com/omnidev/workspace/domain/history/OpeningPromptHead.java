package com.omnidev.workspace.domain.history;

import java.io.IOException;
import java.io.InputStream;

/** Loads the bundled first-message title model on the first history refresh that needs it. */
public final class OpeningPromptHead {
  public static final String ASSET_PATH = "omni-models/opening-prompt-title-v1.bin";
  public static final String TOPIC_ASSET_PATH = "omni-models/history-topic-v1.bin";
  public static final String QUALITY_ASSET_PATH = "omni-models/opening-prompt-title-v11.bin";
  private static final double QUALITY_MIN_MARGIN = 0.5;
  // Margin is in the quantized asset's integer score units.
  private static final long MIN_MARGIN = 33;

  @FunctionalInterface
  public interface Source {
    InputStream open() throws IOException;
  }

  private static final Asset title = new Asset();
  private static final Asset topic = new Asset();
  private static Source pendingQuality;
  private static TfidfHead quality;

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

  public static synchronized void setQualitySource(Source source) {
    pendingQuality = source;
    quality = null;
  }

  private static synchronized TfidfHead qualityModel() {
    if (pendingQuality != null) {
      try {
        quality = TfidfHead.load(pendingQuality.open());
      } catch (IOException ignored) {
        // The existing title head stays available when the quality weights cannot be loaded.
      } finally {
        pendingQuality = null;
      }
    }
    return quality;
  }

  static String label(String request) {
    TfidfHead head = qualityModel();
    if (head != null) {
      double[] scores = head.scores(request);
      double first = Double.NEGATIVE_INFINITY;
      double second = Double.NEGATIVE_INFINITY;
      for (double score : scores) {
        if (score > first) {
          second = first;
          first = score;
        } else if (score > second) {
          second = score;
        }
      }
      if (scores.length > 1 && first - second >= QUALITY_MIN_MARGIN) return head.label(scores);
    }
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

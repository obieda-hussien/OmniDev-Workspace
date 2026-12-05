import com.omnidev.workspace.domain.history.ChatMetadataModel;
import com.omnidev.workspace.domain.history.OpeningPromptHead;
import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.util.concurrent.atomic.AtomicInteger;

public final class OpeningPromptIntegration {
  public static void main(String[] args) {
    String request = "Add a column to my Room database with a migration that preserves rows";
    OpeningPromptHead.setSource(() -> { throw new FileNotFoundException(); });
    expect("Fallback", request, null);
    OpeningPromptHead.setSource(() -> new ByteArrayInputStream(new byte[] {1, 2, 3}));
    expect("Fallback", request, null);
    AtomicInteger loads = new AtomicInteger();
    OpeningPromptHead.setSource(() -> {
      loads.incrementAndGet();
      return new FileInputStream(args[0]);
    });
    expect("Fallback", "Can you take a look?", null);
    expect("Fallback", "Please fix Gradle tests", null);
    expect("Fallback", "My token: abc123. " + request, null);
    expect("Fallback", "الموبايل بيوصل بالراوتر لكن مفيش أي صفحة بتفتح", null);
    expect("Room database migration", request, " ");
    expect("Room database migration", request, null);
    expect("إشعارات التطبيق", "التنبيهات بتوصل بس من غير صوت أو ظهور على الشاشة", null);
    expect("Wi-Fi connection issues", "Wi-Fi is connected but no websites load on the phone", null);
    expect("Android build with Gradle", "Can you take a look?",
        "Gradle build and dependencies fail during the Android build");
    if (loads.get() != 1) throw new AssertionError("Expected one asset load, got " + loads.get());
    String inquiry = "Find published papers on small models for dialect understanding";
    String legacy = ChatMetadataModel.analyze(java.util.Collections.singletonList(inquiry), "app", "").topic;
    OpeningPromptHead.setTopicSource(() -> { throw new FileNotFoundException(); });
    if (!legacy.equals(ChatMetadataModel.analyze(java.util.Collections.singletonList(inquiry), "app", "").topic))
      throw new AssertionError("Missing topic asset changed the fallback");
    OpeningPromptHead.setTopicSource(() -> new FileInputStream(args[1]));
    String prompt = "Connect my Google Calendar account to Omni";
    String actualTopic = ChatMetadataModel.analyze(java.util.Collections.singletonList(prompt), "app", "").topic;
    if (!"connected_apps".equals(actualTopic)) throw new AssertionError("Expected connected_apps, got " + actualTopic);
    if (!"general".equals(ChatMetadataModel.analyze(java.util.Collections.singletonList("Hello"), "app", "").topic))
      throw new AssertionError("Greeting gained a topic");
    String batteryRequest = "الشحن بينزل بسرعة طول الليل مع إن الشاشة مطفية";
    expect("Fallback", batteryRequest, null);
    OpeningPromptHead.setQualitySource(() -> new ByteArrayInputStream(new byte[] {1, 2, 3}));
    expect("Room database migration", request, null);
    OpeningPromptHead.setQualitySource(() -> new FileInputStream(args[2]));
    expect("استهلاك بطارية الهاتف", batteryRequest, null);
    expect("Room database migration", request, null);
    expect("Fallback", "My token: abc123. " + request, null);
    expect("Android build with Gradle", "Can you take a look?",
        "Gradle build and dependencies fail during the Android build");
    System.out.println("Bundled titles, TF-IDF quality model, topic, redaction, reply and fallback passed.");
  }

  private static void expect(String expected, String request, String reply) {
    String got = ChatMetadataModel.openingTitle(request, reply, "Fallback");
    if (!expected.equals(got)) throw new AssertionError("Expected " + expected + ", got " + got);
  }
}

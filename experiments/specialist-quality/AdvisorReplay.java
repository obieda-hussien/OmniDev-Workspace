import com.omnidev.workspace.domain.neural.OmniSpecialistModels;
import java.nio.file.*;

public class AdvisorReplay {
    public static void main(String[] args) throws Exception {
        Path assets = Paths.get("app/src/main/assets/omni-models");
        OmniSpecialistModels model = OmniSpecialistModels.read(Files.newInputStream(assets.resolve("specialists-v1.bin.gz")));
        OmniSpecialistModels.ReadFallback head = OmniSpecialistModels.ReadFallback.read(Files.newInputStream(assets.resolve("read-advice-v1.bin")));
        for (String file : args) {
            int total = 0, before = 0, after = 0, wrongAdded = 0;
            java.util.List<String> rows = Files.readAllLines(Paths.get(file));
            for (String row : rows.subList(1, rows.size())) {
                String[] cells = row.split("\t", -1);
                String expected = cells[0].equals("NO_TOOL") ? "DEFER" : cells[0];
                for (String text : cells[cells.length-1].split("\\|")) {
                    OmniSpecialistModels.Operation old = model.adviseOperation(text);
                    OmniSpecialistModels.Operation next = model.adviseOperation(text, head);
                    before += expected.equals(old == null ? "DEFER" : old.key) ? 1 : 0;
                    after += expected.equals(next == null ? "DEFER" : next.key) ? 1 : 0;
                    if (old == null && next != null && !expected.equals(next.key)) wrongAdded++;
                    total++;
                }
            }
            System.out.printf("%s %d -> %d / %d added wrong %d%n", file,before,after,total,wrongAdded);
            if (after < before || wrongAdded != 0) throw new AssertionError(file);
        }
    }
}

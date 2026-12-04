import com.omnidev.workspace.domain.history.ChatMetadataModel.Result;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
public final class TransferReplay {
 static HistoryFocusReplay.Labeled choose(HistoryFocusReplay.Labeled scoped,String s) {
   if(s.isEmpty())return scoped;
   Result r=HistoryFocusReplay.run(Collections.singletonList(s));
   if(r.topic.equals("general")||r.topic.equals("uncategorized"))return scoped;
   return new HistoryFocusReplay.Labeled(r.topic,scoped.serviceTags);
 }
 public static void main(String[] args)throws Exception{
  HistoryFocusReplay.Labeled r=choose(new HistoryFocusReplay.Labeled("writing","|telegram|"),"Compare these papers and cite reliable sources");
  if(!r.topic.equals("research")||!r.serviceTags.equals("|telegram|"))throw new AssertionError("learned scope may not change tags");
  System.out.println("set\tid\tgroup\texpected\tbase\trules\tlast_only\tlearned\tunguarded\tbase_tags\tlearned_tags\tbase_ok\trules_ok\tlast_ok\tlearned_ok\tunguarded_ok");
  for(String file:args) {
   Map<String,int[]> acc=new LinkedHashMap<>();
   for(String line:Files.readAllLines(Paths.get(file),StandardCharsets.UTF_8)){
    String[] cols=line.split("\\t",-1);
    if(cols.length!=3)throw new AssertionError("scored schema");
    String[] x=cols[0].split("\\^",-1);
    List<String> ts=new ArrayList<>(Arrays.asList(x).subList(5,x.length));
    if(file.startsWith("transfer"))for(int j=0;j<3;j++)ts.add(0,ts.get(0));
    HistoryFocusReplay.Labeled base=new HistoryFocusReplay.Labeled(HistoryFocusReplay.run(ts));
    HistoryFocusReplay.Labeled rules=HistoryFocusReplay.marked(ts,false);
    HistoryFocusReplay.Labeled last=choose(rules,ts.get(ts.size()-1));
    String finalTurn=ts.get(ts.size()-1);
    boolean knownSide=HistoryFocusReplay.SIDE.matcher(com.omnidev.workspace.domain.history.ChatMetadataModel.normalize(finalTurn)).find();
    HistoryFocusReplay.Labeled learned=choose(rules,knownSide?"":cols[1]), unguarded=choose(rules,cols[2]);
    if(!rules.serviceTags.equals(learned.serviceTags))throw new AssertionError("unexpected tag change");
    HistoryFocusReplay.Labeled[] arms={base,rules,last,learned,unguarded};
    int[] g=acc.computeIfAbsent(x[1],z->new int[12]);
    g[0]++;
    ArrayList<String> fields=new ArrayList<>(Arrays.asList(file,x[0],x[1],x[2]));
    for(HistoryFocusReplay.Labeled y:arms)fields.add(y.topic);
    fields.add(base.serviceTags);fields.add(learned.serviceTags);
    for(int j=0;j<arms.length;j++){
      if(arms[j].topic.equals(x[2]))g[j+1]++;
      boolean m=HistoryFocusReplay.ok(arms[j],x[2],x[3],x[4]);
      if(m)g[j+6]++;
      if(j==3&&HistoryFocusReplay.ok(rules,x[2],x[3],x[4])&&!m)g[11]++;
      fields.add(Boolean.toString(m));
    }
    System.out.println(String.join("\t",fields));
   }
   acc.forEach((k,v)->System.err.println(file+" "+k+" n/topic[5]/joint[5]/learned_regressions="+Arrays.toString(v)));
  }
 }
}

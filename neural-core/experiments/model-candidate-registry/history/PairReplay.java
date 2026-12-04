import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
public final class PairReplay {
 public static void main(String[] args)throws Exception{
  String[] names={"actual","rules","latest","pointwise","contrast"};
  Map<String,int[]> good=new LinkedHashMap<>();
  Map<String,int[]> pair=new LinkedHashMap<>();
  for(String row:Files.readAllLines(Paths.get(args[0]),StandardCharsets.UTF_8)){
   String[] f=row.split("\\t",-1);
   List<String> context=new ArrayList<>(Collections.nCopies(4,f[4]));
   context.add(f[5]);
   HistoryFocusReplay.Labeled old=new HistoryFocusReplay.Labeled(HistoryFocusReplay.run(context)), rules=HistoryFocusReplay.marked(context,false);
   HistoryFocusReplay.Labeled latest=TransferReplay.choose(rules,f[5]);
   HistoryFocusReplay.Labeled p=f[6].equals("1")?latest:rules,c=f[7].equals("1")?latest:rules;
   if(!p.serviceTags.equals(rules.serviceTags)||!c.serviceTags.equals(rules.serviceTags))throw new AssertionError();
   HistoryFocusReplay.Labeled[] vals={old,rules,latest,p,c};
   String group=f[1]+"-"+f[2];
   int[] acc=good.computeIfAbsent(group,x->new int[5]);int[] tot=good.computeIfAbsent(group+"-n",x->new int[1]);tot[0]++;
   int[] pp=pair.computeIfAbsent(f[0],x->new int[5]);
   ArrayList<String> result=new ArrayList<>(Arrays.asList(f[0],group,f[3]));
   for(int i=0;i<vals.length;i++){
     if(vals[i].topic.equals(f[3])){acc[i]++;pp[i]++;}
     result.add(vals[i].topic);
   }
   System.out.println(String.join("\t",result));
  }
  int[] both=new int[5];
  for(int[] a:pair.values())for(int i=0;i<a.length;i++)if(a[i]==2)both[i]++;
  System.err.println(Arrays.toString(names));
  good.forEach((k,v)->System.err.println(k+" "+Arrays.toString(v)));
  System.err.println("both arms of pair "+Arrays.toString(both)+" / "+pair.size());
 }
}

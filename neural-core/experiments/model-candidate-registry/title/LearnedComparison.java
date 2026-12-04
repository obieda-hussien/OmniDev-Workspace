import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.regex.Pattern;
import java.util.*;
public class LearnedComparison {
 public static void main(String[] args) throws Exception {
  for (String file : args) {
   Map<String,int[]> rows=new LinkedHashMap<>();
   System.out.println("file\tid\tcohort\tbaseline\tstrict\tlearned\tstrictThenLearned\tcleanText\tbaseOK\tstrictOK\tlearnedOK\tunionOK");
   for(String line:Files.readAllLines(Paths.get(file), StandardCharsets.UTF_8)) {
    String[] f=line.split("\\t",-1);
    if(f.length!=8)throw new IllegalArgumentException("invalid row");
    String a=OpeningFocusEvaluation.title(f[3],f[4]);
    String s=OpeningFocusEvaluation.focus(f[3],false);
    String x=s==null?a:OpeningFocusEvaluation.title(s,f[4]);
    String t=f[7].isEmpty()?a:OpeningFocusEvaluation.title(f[7],f[4]);
    String u=s==null?t:x;
    String o=f[2].isEmpty()?"":OpeningFocusEvaluation.title(f[2],f[4]);
    Pattern pat=Pattern.compile(f[5],66);
    boolean ao=pat.matcher(a).find(),xo=pat.matcher(x).find(),to=pat.matcher(t).find(),uo=pat.matcher(u).find();
    int[] c=rows.computeIfAbsent(f[1],z->new int[9]);
    c[0]++;if(ao)c[1]++;if(xo)c[2]++;if(to)c[3]++;if(uo)c[4]++;if(!a.equals(t))c[5]++;if(!a.equals(u))c[6]++;if(t.equals(o))c[7]++;if(!a.equals(x))c[8]++;
    System.out.println(String.join("\t",file, f[0],f[1],a,x,t,u,o,Boolean.toString(ao),Boolean.toString(xo),Boolean.toString(to),Boolean.toString(uo)));
   }
   rows.forEach((g,c)->System.err.println(file+" "+g+" total/base/strict/learned/combined/learnedChanged/combinedChanged/learnedExact/strictChanged="+Arrays.toString(c)));
  }
 }
}

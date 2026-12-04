import com.omnidev.workspace.domain.neural.OmniSpecialistModels;
import java.io.*;
import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.*;

public class StepAdvice{
 static final Pattern SEP=Pattern.compile("(?iu)(?:,|،)?\\s+(?:and\\s+then|then|وبعدين|وبعد\\s+كده|وبعد\\s+ذلك|ثم)\\s+");
 static final Pattern NON=Pattern.compile("^(?:ده مجرد مثال|اعرض الكود ده بس كمثال|قوللي ايه الفرق|لو بعدين|if i ask|i want an explanation only|ما تعملش|لا |ل ا|بلاش|مش عايز|متفتحش|اشرح بس|اشرح |سيب |don t|do not|explain |forget the idea)(?:.*)$");
 static final Pattern DEP=Pattern.compile("(?iu)(?:^قبل ما|^show the first result after|اول نتيجه|اول واحده|اللي هتطلع|first result|whichever|for each file it finds|اختار منها|الجلسه المطلوبه)");
 static final Map<String,String> FALLBACK=new HashMap<>();
 static String strip(String s){return s.trim().replaceAll("^[,،;؛:\\s]+|[,،;؛:\\s]+$","");}
 static String item(OmniSpecialistModels m,String u,Set<String> allowed){return QuoteAdvice.advice(m,u,allowed);}
 static String word(OmniSpecialistModels m,String u,Set<String> allowed,boolean guarded,boolean fallback){
   if(guarded&&u.length()>900)return "DEFER";
   String[] quotes=QuoteAdvice.scope(u);
   if(guarded&&QuoteAdvice.MARKS.matcher(u).find()){
     if(!QuoteAdvice.adopter(quotes))return NON.matcher(QuoteAdvice.norm(u)).matches()?"NONE":"DEFER";
     String candidate=quotes[1];
     if(SEP.matcher(candidate).find()||DEP.matcher(QuoteAdvice.norm(candidate)).find())return "DEFER";
     return item(m,candidate,allowed);
   }
   String n=QuoteAdvice.norm(u);
   if(guarded&&NON.matcher(n).matches())return "NONE";
   if(guarded&&DEP.matcher(n).find())return "DEFER";
   String[] pieces=SEP.split(u,-1);
   if(guarded&&pieces.length>3)return "DEFER";
   ArrayList<String> out=new ArrayList<>();
   for(String raw:pieces){
     String p=strip(raw), pn=QuoteAdvice.norm(p);
     if(p.isEmpty())return "DEFER";
     if(guarded&&(NON.matcher(pn).matches()||pn.startsWith("لا استني")||
         pn.startsWith("لا بلاش")||pn.startsWith("استني بلاش")))continue;
     String a=item(m,p,allowed);
     if(fallback&&a.equals("NONE")){String hint=FALLBACK.get(p);if(allowed.contains(hint)&&QuoteAdvice.READ.contains(hint))a=hint;}
     if(!a.equals("NONE"))out.add(a);
     else if(guarded&&pieces.length>1)return "DEFER";
   }
   return out.isEmpty()?"NONE":String.join(",",out);
 }
 public static void main(String[] args)throws Exception{
   OmniSpecialistModels m;try(InputStream in=Files.newInputStream(Paths.get("model/specialists-v1.bin.gz"))){m=OmniSpecialistModels.read(in);}
   Set<String> allow=QuoteAdvice.READ;
   for(String l:Files.readAllLines(Paths.get("fallback.tsv"),StandardCharsets.UTF_8)){
      String[] parts=l.split("\\t",2);FALLBACK.put(parts[0],parts[1]);
   }
   Map<String,int[]> totals=new LinkedHashMap<>();
   System.out.println("id\tgroup\twant\tsingle\tblind_split\tscoped\tscoped_plus_student");
   for(String l:Files.readAllLines(Paths.get(args[0]),StandardCharsets.UTF_8)){
     if(l.isEmpty()||l.startsWith("#"))continue;
     String[] x=l.split("\\^",4);
     String one=item(m,x[3],allow),blind=word(m,x[3],allow,false,false), safe=word(m,x[3],allow,true,false), plus=word(m,x[3],allow,true,true);
     int[] c=totals.computeIfAbsent(x[1],z->new int[6]);c[0]++;
     if(one.equals(x[2]))c[1]++;if(blind.equals(x[2]))c[2]++;if(safe.equals(x[2]))c[3]++;
     if(!x[2].equals("DEFER")&&safe.equals("DEFER"))c[4]++;if(plus.equals(x[2]))c[5]++;
     if(!x[2].equals("DEFER")&&!x[2].equals("NONE"))for(String key:x[2].split(",")){
       Set<String> removed=new HashSet<>(allow);removed.remove(key);
       if(Arrays.asList(word(m,x[3],removed,true,true).split(",")).contains(key))throw new AssertionError("disallowed recommendation");
     }
     System.out.println(String.join("\t",x[0],x[1],x[2],one,blind,safe,plus));
   }
   totals.forEach((k,v)->System.err.println(k+" total/single/blind/scoped/unexpecteddefer/plus="+Arrays.toString(v)));
 }
}

import com.omnidev.workspace.domain.neural.OmniSpecialistModels;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

public final class QuoteAdvice {
 static final Pattern QUOTE=Pattern.compile("«([^«»]{3,256})»|“([^“”]{3,256})”|\"([^\"]{3,256})\"");
 static final Pattern MARKS=Pattern.compile("[«»“”\"]");
 static final Set<String> PRE=new HashSet<>(Arrays.asList(
   "اعمل اللي جوا الاقتباس دلوقتي","اللي بين الاقتباس ده طلبي الحالي","نفذ النص المقتبس دلوقتي",
   "نفذ اللي جوا الاقتباس","الطلب المقتبس ده نفذه دلوقتي","do the request in quotes now",
   "please use this as my current request","my request is the quoted text","please act on the quoted request now"
 ));
 static final Set<String> POST=new HashSet<>(Arrays.asList("ده الطلب اللي عايزك تنفذه","is my current request do it now"));
 static String norm(String v){
   v=Normalizer.normalize(v,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
      .replace('أ','ا').replace('إ','ا').replace('آ','ا').replace('ى','ي').replace('ة','ه');
   return v.replaceAll("\\p{M}","").replaceAll("[^\\p{L}\\p{N}]+"," ").trim();
 }
 static String[] scope(String s){
   if(s.length()>512)return null;
   Matcher m=QUOTE.matcher(s);
   if(!m.find())return null;
   String right=s.substring(m.end()),left=s.substring(0,m.start());
   String in=m.group(1)!=null?m.group(1):m.group(2)!=null?m.group(2):m.group(3);
   if(left.indexOf('?')>=0||left.indexOf('؟')>=0||right.indexOf('?')>=0||right.indexOf('؟')>=0)return null;
   if(m.find()||MARKS.matcher(right+left).find()||MARKS.matcher(in).find())return null;
   return new String[]{norm(left),in.trim(),norm(right)};
 }
 static boolean adopter(String[] sc){
   return sc!=null&&(sc[2].isEmpty()&&PRE.contains(sc[0])||sc[0].isEmpty()&&POST.contains(sc[2]));
 }
 static Set<String> READ=new HashSet<>(Arrays.asList("git_manager/status","git_manager/diff","git_manager/log","task_manager/list","web_search","fetch_page","list_chat_sessions","search_messages"));
 static String advice(OmniSpecialistModels model,String q,Set<String> eligible){
   OmniSpecialistModels.Operation op=model.adviseOperation(q);
   if(op==null||!READ.contains(op.key)||!eligible.contains(op.key))return "NONE";
   return op.key;
 }
 static String scoped(OmniSpecialistModels model,String text,Set<String> eligible){
   String[] s=scope(text);
   if(!MARKS.matcher(text).find())return advice(model,text,eligible);
   return adopter(s)?advice(model,s[1],eligible):"NONE";
 }
 public static void main(String[] args)throws Exception{
  OmniSpecialistModels m;try(InputStream in=Files.newInputStream(Paths.get("model/specialists-v1.bin.gz"))){m=OmniSpecialistModels.read(in);}
  if(adopter(scope("Don't do the request in quotes now: “show Git status”")))throw new AssertionError();
  if(adopter(scope("Do the request in quotes now: “show Git status” and “open this page”")))throw new AssertionError();
  if(adopter(scope("Do the request in quotes now: “show Git status")))throw new AssertionError();
  if(!scoped(m,"Do the request in quotes now: “delete the task”",new HashSet<>(Arrays.asList("task_manager/delete"))).equals("NONE"))throw new AssertionError();
  Map<String,int[]> counts=new LinkedHashMap<>();int withheld=0;
  System.out.println("id\tgroup\twant\tpackaged\tquote_always\tquote_scoped\tadopted");
  for(String line:Files.readAllLines(Paths.get(args[0]),StandardCharsets.UTF_8)){
     if(line.isEmpty()||line.startsWith("#"))continue;
     String[] f=line.split("\\^",4);String text=f[3];String[] q=scope(text);boolean adopted=adopter(q);
     String cur=advice(m,text,READ);
     String broad=q==null?"NONE":advice(m,q[1],READ);
     String scoped=scoped(m,text,READ);
     if(!f[2].equals("NONE")){
       Set<String> eligible=new HashSet<>(READ);eligible.remove(f[2]);
       if(scoped(m,text,eligible).equals(f[2]))throw new AssertionError("ineligible advice");
       if(scoped.equals(f[2]))withheld++;
     }
     int[] a=counts.computeIfAbsent(f[1],x->new int[5]);a[0]++;
     if(cur.equals(f[2]))a[1]++;if(broad.equals(f[2]))a[2]++;if(scoped.equals(f[2]))a[3]++;if(adopted)a[4]++;
     System.out.println(String.join("\t",f[0],f[1],f[2],cur,broad,scoped,Boolean.toString(adopted)));
  }
  counts.forEach((k,v)->System.err.println(k+" total/packaged/quote_always/quote_scoped/adopted="+Arrays.toString(v)));
  System.err.println("verified availability blocks="+withheld);
 }
}

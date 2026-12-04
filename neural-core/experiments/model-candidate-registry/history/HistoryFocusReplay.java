import com.omnidev.workspace.domain.history.ChatMetadataModel;
import com.omnidev.workspace.domain.history.ChatMetadataModel.Result;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

public final class HistoryFocusReplay {
  static final Pattern QUOTE=Pattern.compile("(?s)```.*?(?:```|$)|`[^`]*`|«[^»]*»|“[^”]*”|\"[^\"]*\"|‘[^’]*’");
  static final Pattern REPORTED=Pattern.compile("(?iu)مثال\\s+من\\s+شات\\s+تاني|من\\s+كلام\\s+غيري|السجل\\s+المنسوخ|اقتباس\\s+من\\s+اللوج|في\\s+السجل\\s+القديم|مثال\\s+من\\s+حوار\\s+تاني|مقتبس\\s+من\\s+دردشة\\s+تانية|copied\\s+from\\s+another\\s+chat|from\\s+an\\s+unrelated\\s+log|example\\s+from\\s+another\\s+chat|quoted\\s+from\\s+the\\s+logs|unrelated\\s+quote");
  static final Pattern SIDE=Pattern.compile("^(?:علي الهامش بس|علي فكره بس|مش موضوعنا|just a side note|side note only|not part of this request)(?: |$)");
  static final Pattern SWITCH=Pattern.compile("^(?:طب اركن حكايه|خلصنا من اللي فات|different request now|let s switch gears|خليني في موضوع مختلف|سيب السوال الاول|new topic|موضوع جديد|move on to a different task|طلب تاني خالص)(?: |$)");
  static Result run(List<String> ts){ return ChatMetadataModel.analyze(ts,"app",""); }
  static class Labeled {
    final String topic, serviceTags;
    Labeled(String t,String s){ topic=t;serviceTags=s; }
    Labeled(Result r){ this(r.topic,r.serviceTags); }
  }
  static Labeled marked(List<String> input,boolean broad){ return marked(input,broad,"app",""); }
  static Labeled marked(List<String> input,boolean broad,String source,String packageName){
    List<String> clean=new ArrayList<>();
    String last=null;
    for(String t:input){
      String ev=t; Matcher q=QUOTE.matcher(t);
      if(broad)ev=q.replaceAll(" ");
      else if(REPORTED.matcher(t).find())ev=q.replaceAll(" ");
      if(!broad&&input.size()>1&&SIDE.matcher(ChatMetadataModel.normalize(ev)).find())continue;
      if(!ev.trim().isEmpty())clean.add(ev);
      last=ev;
    }
    if(clean.isEmpty())return new Labeled(ChatMetadataModel.analyze(input,source,packageName));
    Result base=ChatMetadataModel.analyze(clean,source,packageName);
    if(!broad&&clean.size()>1&&last!=null&&SWITCH.matcher(ChatMetadataModel.normalize(last)).find()) {
       int p=last.indexOf(':');
       if(p<0)p=last.indexOf('،');
       String focus=p>=0 ? last.substring(p+1).trim(): last;
       Result f=run(Collections.singletonList(focus));
       if(!"general".equals(f.topic)&&!"uncategorized".equals(f.topic))return new Labeled(f.topic,base.serviceTags);
    }
    return new Labeled(base);
  }
  static boolean ok(Labeled r,String topic,String include,String exclude){
    return r.topic.equals(topic) && (include.isEmpty()||r.serviceTags.contains("|"+include+"|"))
      && (exclude.isEmpty()||!r.serviceTags.contains("|"+exclude+"|"));
  }
  public static void main(String[] a) throws Exception{
    if(!run(Collections.singletonList("Find unread messages on WhatsApp")).serviceTags.contains("|whatsapp|"))throw new AssertionError();
    if(!marked(Arrays.asList("Please find my unread messages","Find unread messages in \"Telegram\""),false).serviceTags.contains("|telegram|"))throw new AssertionError("direct quote lost");
    if(marked(Arrays.asList("Plan a gym schedule","Copied from another chat: \"Unread Slack messages\""),false).serviceTags.contains("|slack|"))throw new AssertionError("reported quote retained");
    List<String> shift=Arrays.asList("Find unread messages in Slack","New topic: Plan a study and revision schedule");
    Labeled fromTelegram=marked(shift,false,"telegram","");
    if(!fromTelegram.topic.equals("personal")||!fromTelegram.serviceTags.contains("|telegram|")||!fromTelegram.serviceTags.contains("|slack|"))throw new AssertionError("historical or source tag lost");
    if(!marked(shift,false,"app","com.whatsapp").serviceTags.contains("|whatsapp|"))throw new AssertionError("package tag lost");
    Map<String,int[]> totals=new LinkedHashMap<>();
    System.out.println("id\tgroup\texpected\tbase\tbroad\tselective\tbaseTags\tbroadTags\tselectiveTags\tbaseOK\tbroadOK\tselectiveOK");
    for(String l:Files.readAllLines(Paths.get(a[0]),StandardCharsets.UTF_8)){
       if(l.isEmpty()||l.startsWith("#"))continue;
       String[] x=l.split("\\^",-1);
       List<String> ts=Arrays.asList(x).subList(5,x.length);
       Labeled b=new Labeled(run(ts)), q=marked(ts,true), s=marked(ts,false);
       boolean bo=ok(b,x[2],x[3],x[4]),qo=ok(q,x[2],x[3],x[4]),so=ok(s,x[2],x[3],x[4]);
       int[] m=totals.computeIfAbsent(x[1],k->new int[8]);
       m[0]++;if(b.topic.equals(x[2]))m[1]++;if(q.topic.equals(x[2]))m[2]++;if(s.topic.equals(x[2]))m[3]++;
       if(bo)m[4]++;if(qo)m[5]++;if(so)m[6]++;if(bo&&!so)m[7]++;
       System.out.println(String.join("\t",x[0],x[1],x[2],b.topic,q.topic,s.topic,b.serviceTags,q.serviceTags,s.serviceTags,
          Boolean.toString(bo),Boolean.toString(qo),Boolean.toString(so)));
    }
    totals.forEach((k,v)->System.err.println(k+" n/baseTopic/broadTopic/selectiveTopic/baseAll/broadAll/selectiveAll/regression="+Arrays.toString(v)));
    if(a.length<2)return;
    int n=0,base=0,sel=0,changes=0;
    for(String l:Files.readAllLines(Paths.get(a[1]),StandardCharsets.UTF_8)){
       if(!l.startsWith("test\t"))continue;
       String[] f=l.split("\t",-1);n++;
       Result b=run(Collections.singletonList(f[2])); Labeled s=marked(Collections.singletonList(f[2]),false);
       if(b.topic.equals(f[1]))base++;
       if(s.topic.equals(f[1]))sel++;
       if(!s.topic.equals(b.topic)||!s.serviceTags.equals(b.serviceTags))changes++;
    }
    System.err.printf("repository single-turn=%d base=%d selective=%d changed=%d%n",n,base,sel,changes);
  }
}

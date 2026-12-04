import com.omnidev.workspace.domain.history.ChatMetadataModel;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

public final class OpeningFocusEvaluation {
    private static final Pattern QUOTED = Pattern.compile("(?s)```.*?(?:```|$)|`[^`]*`|«[^»]*»|“[^”]*”|\"[^\"]*\"");
    private static final String BOUND = "(?:^|[.!?؟,،;؛:\\n]\\s*)";
    private static final String PHRASES =
        "(?:سيب\\s+(?:ده\\s+دلوقتي|موضوع\\s+المذاكرة)|خلينا\\s+في\\s+ده\\s+بدل\\s+الأول|مش\\s+ده\\s+اللي\\s+عايزه|"
        + "غيرت\\s+رأيي|بلاش\\s+الموضوع\\s+الأول|(?:لا\\s+)?(?:أنا\\s+)?قصدي|تغيير\\s+موضوع|مش\\s+ده\\s+قصدي|"
        + "(?:خلاص\\s+)?فكك\\s+من\\s+الأول|بدّل\\s+الموضوع|"
        + "scratch\\s+that|ignore\\s+the\\s+earlier\\s+request|change\\s+of\\s+plan|never\\s+mind\\s+that|new\\s+topic)";
    private static final Pattern STRICT = Pattern.compile(BOUND+PHRASES+"(?=[\\s:؛،,.;]|$)[\\s:؛،,.;]*", 66);
    private static final Pattern BROAD = Pattern.compile(
        BOUND+"(?:"+PHRASES+"|instead|انسى\\s+كلامي|موضوع\\s+جديد)(?=[\\s:؛،,.;]|$)[\\s:؛،,.;]*",66);

    static String focus(String q, boolean broad) {
        int n=Math.min(q.length(),4096);
        q=q.substring(0,n);
        StringBuilder mutable=new StringBuilder(q);
        Matcher quotes=QUOTED.matcher(q);
        while(quotes.find()) for(int i=quotes.start();i<quotes.end();i++) mutable.setCharAt(i,' ');
        String visible=mutable.toString();
        Matcher m=(broad?BROAD:STRICT).matcher(visible);
        int at=-1;
        while(m.find())at=m.end();
        if(at<0)return null;
        String next=visible.substring(at).trim();
        if(next.length()<10||next.split("\\s+").length<3||
             next.matches("(?i)^(?:of|if|لو|بس|لكن|هكذا|مثال)\\b.*")) return null;
        return next;
    }

    static String title(String q,String reply) {
        String fallback=ChatMetadataModel.analyze(Collections.singletonList(q),"app","").title;
        return ChatMetadataModel.openingTitle(q,reply,fallback);
    }

    static boolean accepted(Pattern x,String title){return x.matcher(title).find();}

    public static void main(String[] args)throws Exception{
        if(focus("عايز أراجع Git. لا قصدي شوف توقيع APK",false)==null)throw new AssertionError("Arabic boundary");
        if(focus("Keep Room. \"Scratch that: Fix battery drain\"",false)!=null)throw new AssertionError("quoted text");
        if(focus("Explain Compose. Instead of a long intro, get to it.",true)!=null)throw new AssertionError("instead of");
        if(focus("Review Git. Scratch that:",false)!=null)throw new AssertionError("missing continuation");
        int[] baselineCorrect=new int[4], strictCorrect=new int[4], broadCorrect=new int[4], oracleCorrect=new int[4], ct=new int[4],strictTriggers=new int[4],broadTriggers=new int[4];
        System.out.println("id\tgroup\tbaseline\tstrict\tbroad\toracle\tbaseline_ok\tstrict_ok\tbroad_ok\toracle_ok");
        for(String row:Files.readAllLines(Paths.get(args[0]),StandardCharsets.UTF_8)){
            if (row.isEmpty()||row.startsWith("#"))continue;
            String[] f=row.split("\\|",6);
            int i=Arrays.asList("shift-eg","shift-en","keep-eg","keep-en").indexOf(f[1]);
            if(i<0)throw new AssertionError(f[1]);
            ct[i]++;
            Pattern want=Pattern.compile(f[5], 66);
            String a=title(f[3],f[4]), o=title(f[2],f[4]), s=focus(f[3],false), b=focus(f[3],true);
            if(s!=null)strictTriggers[i]++;if(b!=null)broadTriggers[i]++;
            String x=s==null?a:title(s,f[4]), y=b==null?a:title(b,f[4]);
            boolean aa=accepted(want,a), xx=accepted(want,x), yy=accepted(want,y),oo=accepted(want,o);
            if(aa)baselineCorrect[i]++;if(xx)strictCorrect[i]++;if(yy)broadCorrect[i]++;if(oo)oracleCorrect[i]++;
            System.out.println(f[0]+"\t"+f[1]+"\t"+a+"\t"+x+"\t"+y+"\t"+o+"\t"+aa+"\t"+xx+"\t"+yy+"\t"+oo);
        }
        for(int i=0;i<ct.length;i++)System.err.printf("group=%d total=%d base=%d strict=%d broad=%d clean_user_text=%d triggers=%d/%d%n",i,ct[i],baselineCorrect[i],strictCorrect[i],broadCorrect[i],oracleCorrect[i],strictTriggers[i],broadTriggers[i]);
        if(args.length>1){
            int total=0,correct=0,strictChanges=0,broadChanges=0;
            for(String row: Files.readAllLines(Paths.get(args[1]),StandardCharsets.UTF_8)){
                String[] f=row.split("\\t",-1);
                if(f[0].equals("split")||f[0].equals("train"))continue;
                total++;
                String a=title(f[2],f[3]), s=focus(f[2],false),b=focus(f[2],true);
                if(s!=null&&!a.equals(title(s,f[3])))strictChanges++;
                if(b!=null&&!a.equals(title(b,f[3])))broadChanges++;
            }
            System.err.printf("legacy=%d strict_title_changes=%d broad_title_changes=%d%n",total,strictChanges,broadChanges);
        }
    }
}

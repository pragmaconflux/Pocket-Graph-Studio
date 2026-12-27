import com.abrah.nightmare.*;
import java.util.*;

class Check055 {
    static StudioGraph set(StudioGraph g,int id,String text){
        var n=g.getIndex().get(id);
        var p=new LinkedHashMap<>(n.getParams());p.put("text",text);
        return g.replace(n.copy(id,n.getKind(),n.getX(),n.getY(),p,n.getIns(),n.getWidth(),n.getExtra(),n.getCollapsed(),n.getGroup(),n.getTint()));
    }
    public static void main(String[] args){
        var c=StudioGraph.Companion;
        var g=c.starter(new PocketComfy.Plan("Landscape",512,512,42));
        for(int length:new int[]{4096,4097,8192,32768,32769,65536}){
            String positive="a".repeat(length-5)+" snow",negative="b".repeat(length-5)+" rain";
            var p=c.read(set(set(g,5,positive),6,negative).json()).compile();
            if(!positive.equals(p.getPositive()) || !negative.equals(p.getNegative()))throw new AssertionError("Truncated "+length);
        }
        for(int id:new int[]{5,6})try{
            set(g,id,"x".repeat(65537)).compile();throw new AssertionError("Oversize accepted");
        }catch(IllegalArgumentException ok){if(!ok.getMessage().contains("65,536"))throw ok;}
        var help=StudioPrompt.INSTANCE;
        if(!help.warning(4096).isEmpty() || !help.warning(4097).contains("Extended") ||
           !help.warning(8192).contains("Extended") || !help.warning(8193).contains("cut off"))throw new AssertionError();
        System.out.println("PASS positive and negative 65536-char workflow round trips and context warning thresholds");
    }
}

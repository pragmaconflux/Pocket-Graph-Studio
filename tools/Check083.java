import com.abrah.nightmare.*;
import static com.abrah.nightmare.StudioPipelineKt.*;
import java.nio.file.*;
import java.util.*;

class Check083 {
    static void check(boolean condition,String why){if(!condition)throw new AssertionError(why);}
    static StudioGraph toggle(StudioGraph g,int id){return toggleBypass(g,id);}
    static StudioGraph set(StudioGraph g,int id,String key,String value){return Check070.set(g,id,key,value);}
    static StudioGraph reload(StudioGraph g){return StudioGraph.Companion.read(g.json());}
    public static void main(String[] args)throws Exception {
        var g=StudioGraph.Companion.read(Files.readString(Path.of(args[0])));
        // Reconstruct the 0.8.3 fixture from the current wired example.
        if(g.getIndex().containsKey(16) && g.getIndex().get(16).getKind()==StudioType.DETAIL)
            g=unroute(toggle(g,16));
        var normal=pipeline(g);
        check(normal.getStages().size()==1 && normal.getStages().getFirst().getNode().getKind()==StudioType.UPSCALE,"Neural example");
        var off=reload(toggle(g,15));
        check(off.getIndex().get(15).getBypassed() && off.getIndex().get(15).getPinned(),"off and pinned");
        check(off.getIndex().get(15).getIns().equals(g.getIndex().get(15).getIns()),"wiring");
        check(pipeline(off).getStages().isEmpty() && pipeline(off).getSave() && off.compile().equals(g.compile()),"original only");
        check(pipeline(off.batch().getFirst().getFirst()).getStages().isEmpty(),"batch skipped");
        check(pipeline(reload(toggle(off,15))).equals(normal),"restore upscale");
        var chained=insertImage(g,StudioType.SHARP);
        var ro=chained.add(StudioType.ROUTE_IMAGE,0,0).connect(15,17,"in").connect(17,16,"image");
        check(pipeline(reload(toggle(toggle(ro,16),15))).getStages().isEmpty(),"bypass through a reroute");
        var neg=set(g,6,"text","fog");
        check(toggle(neg,6).compile().getNegative().isEmpty() && toggle(reload(toggle(neg,6)),6).compile().getNegative().equals("fog"),"negative");
        for(int id:List.of(1,2,3,5,7,8,9,10))check(!canBypass(g,g.getIndex().get(id)),"required node "+id);
        check(reload(toggle(g,4)).compile().getSpeed()==0 && toggle(reload(toggle(g,4)),4).compile().getSpeed()==1,"LoRA");
        var parts=g.add(StudioType.LIGHT,0,0).connect(5,16,"positive").connect(16,8,"positive");
        parts=set(parts,16,"phrase","studio light");
        check(parts.compile().getPositive().contains("studio light") && toggle(parts,16).compile().equals(g.compile()),"optional prompt");
        var sub=neg.addSubtraction();
        check(toggle(sub,16).compile().equals(neg.compile()),"subtraction");
        var base=g.getIndex().get(5).getSheet();
        var s=base.set("s1.feet","barefoot").set("s1.headwear","green hat").set("s2.headwear","red cap")
            .set("w:s1.headwear","1.2").set("w:s1.feet","0.9");
        var edited=Check080.sheet(g,s);
        for(String k:List.of("feet","headwear")){
            String key="s1."+k;
            var linked=reload(set(set(edited,5,"target0",key),11,"photo","a".repeat(64)));
            String prompt=linked.compile().getPositive();
            check(prompt.contains("(green hat:1.2)") && prompt.contains("(barefoot:0.9)") && pipeline(linked).getGuides().size()==1,"fields");
            var muted=reload(Check080.sheet(linked,s.set("off:"+key,"1")));
            check(!muted.compile().getPositive().contains(s.get(key)) && muted.compile().getPositive().contains("red cap") && pipeline(muted).getGuides().isEmpty(),"field bypass");
            check(muted.getIndex().get(5).getSheet().get(key).equals(s.get(key)) && muted.getIndex().get(5).getIns().get("reference")==11,"data preserved");
            check(pipeline(toggle(linked,11)).getGuides().isEmpty() && pipeline(toggle(reload(toggle(linked,11)),11)).equals(pipeline(linked)),"reference bypass");
            check(s.add(1).get("s3."+k).equals(s.get(key)) && s.remove(1).get(key).isEmpty(),"subject actions");
        }
        String hidden=s.set("off:s1.clothes","1").compile(List.of());
        check(!hidden.contains("green hat") && !hidden.contains("red jacket") && hidden.contains("barefoot"),"clothing");
        check(StudioKeys.INSTANCE.command(30,true,false,false).equals("bypass"),"Ctrl+B");
        System.out.println("083 passed. Feet, headwear, section and field bypass, images, node toggles, shortcut, pins, batch, reroutes, prompts, LoRA and recovery.");
    }
}

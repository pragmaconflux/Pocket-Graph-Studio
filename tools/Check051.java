import com.abrah.nightmare.*;
import java.nio.file.*;
import java.util.*;
import org.json.JSONObject;

class Check051 {
    static void check(boolean ok,String label){if(!ok) throw new AssertionError(label);}
    static StudioGraph set(StudioGraph g,int id,String key,String value){
        var n=g.getIndex().get(id);
        var p=new LinkedHashMap<>(n.getParams());
        p.put(key,value);
        return g.replace(n.copy(id,n.getKind(),n.getX(),n.getY(),p,n.getIns(),n.getWidth(),n.getExtra(),n.getCollapsed(),n.getGroup(),n.getTint()));
    }
    static void write(StudioGraph g,Path path) throws Exception {
        var data=new JSONObject(g.json()).toString(2);
        check(StudioGraph.Companion.read(data).compile().equals(g.compile()),"Round trip "+path);
        Files.writeString(path,data);
    }
    public static void main(String[] args) throws Exception{
        var c=StudioGraph.Companion;
        var root=Path.of(args[0]);
        var g=c.starter(new PocketComfy.Plan("A detailed wildlife photograph of a red fox wearing a teal knitted scarf sitting beside a small brass lantern in a snow-covered pine forest at dawn, delicate fur, golden rim light, soft shadows, visible texture in the snow.",1024,1024,42));
        var guided=set(g,6,"text","blown highlights, oversaturated colors, harsh contrast, flat lighting");
        check(g.compile().getSpeed()==1.0 && g.compile().getSteps()==4 && g.compile().getCfg()==1.25,"Default");
        for(var bad:List.of(set(g,8,"steps","24"),set(g,8,"sampler","heun"),set(g,8,"scheduler","beta57"))){
            try {bad.compile();throw new AssertionError("Schedule accepted");}
            catch(IllegalArgumentException expected){check(expected.getMessage().contains("4 steps"),"Wrong reason");}
        }
        var plain=set(set(guided,4,"enabled","off"),8,"steps","24");
        check(plain.compile().getSpeed()==0 && plain.compile().getSteps()==24,"Bypass");
        var sub=guided.addSubtraction();
        check(sub.compile().getSubtraction()==0 && !sub.compile().getNegative().isEmpty(),"Guidance");
        check(set(c.read(sub.json()),8,"cfg","1").compile().getSubtraction()>0,"Restore");
        for(String name:List.of("MOSS-SFT-Comparison","MOSS-Text-to-Image","MOSS-Image-to-Image","MOSS-High-Res-Refine")){
            var migrated=c.read(Files.readString(root.resolve("Studio-Workflows-0.5.0/"+name+".json")));
            check(!migrated.json().contains("lora_latest") && migrated.json().contains(PocketComfy.SPEED),"Migration "+name);
            if(name.equals("MOSS-SFT-Comparison"))check(migrated.compile().getSteps()==4 && migrated.compile().getSpeed()==1,"Old comparison");
        }
        var custom=c.read(Files.readString(root.resolve("Studio-Phone-Transfer/MOSS-SFT-Huihui-LoRA.json"))).compile();
        check(custom.getSteps()==4 && custom.getAdapters().size()==1 && custom.getAdapters().get(0).getSecond()==0.8 &&
            custom.getParts().values().stream().anyMatch(s->s.contains("Huihui")),"Alternate components");
        if(args.length>1){
            var dir=Path.of(args[1]);
            write(guided,dir.resolve("Fox-4-step-negatives.json"));
            write(set(g,8,"cfg","1"),dir.resolve("Fox-4-step-fast.json"));
            write(set(plain,8,"cfg","4"),dir.resolve("Fox-24-step-no-speed.json"));
        }
        System.out.println("Passed schedule guards, CFG routing, disabled LoRA, previous templates, Huihui and style.");
    }
}

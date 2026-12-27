import com.abrah.nightmare.*;
import java.nio.file.*;
import java.util.*;
import static com.abrah.nightmare.StudioPipelineKt.*;
public class Check050 {
    static void check(boolean ok,String label){if(!ok) throw new AssertionError(label);}
    static StudioGraph round(StudioGraph g){return StudioGraph.Companion.read(g.json());}
    static StudioGraph set(StudioGraph g,StudioNode n,String key,String value){
        var p=new LinkedHashMap<>(n.getParams());p.put(key,value);
        return g.replace(n.copy(n.getId(),n.getKind(),n.getX(),n.getY(),p,n.getIns(),n.getWidth(),n.getExtra(),n.getCollapsed(),"Test",123));
    }
    public static void main(String[] args)throws Exception{
        var c=StudioGraph.Companion;
        var g=c.starter(new PocketComfy.Plan("a red mug",512,512,42));
        if(args.length==0){checkGraphs(g);return;}
        var root=Path.of(args[0]);
        var base=c.read(Files.readString(root.resolve("MOSS-Base-8steps.json")));
        var p=round(base).compile();
        check("MOSS-Image-Base-Q4_0.gguf".equals(p.getParts().get("model")) && p.getAdapters().size()==1 && p.getSpeed()==0 &&
            p.getAdapters().get(0).getFirst().equals("MOSS-Base-8step.safetensors") && p.getSteps()==8 && p.getCfg()==1,"Base pairing");
        var w=new StudioWeights(Files.readString(Path.of("app/src/main/assets/studio-moss-shapes.json")));
        int projections=w.lora(root.resolve("MOSS-Base-8step.safetensors").toFile());
        System.out.println("Base workflow and real LoRA passed. Projections "+projections);
        checkGraphs(g);
        if(args.length>1)writeExamples(g,p,args);
    }
    static void checkGraphs(StudioGraph g)throws Exception{
        var multi=round(insertImage(insertImage(nextSampler(g),StudioType.REFINE),StudioType.UPSCALE));
        check(pipeline(multi).getStages().size()==3 && pipeline(multi).getSave(),"3 post passes");
        var route=g.add(StudioType.ROUTE_IMAGE,0,0).connect(9,11,"in").connect(11,10,"images");
        check(round(route).compile().equals(g.compile()),"reroute");
        var prompt=g.add(StudioType.SUBJECT,0,0).connect(5,11,"positive").connect(11,8,"positive");
        prompt=round(set(prompt,prompt.getIndex().get(11),"phrase","on a bench"));
        check(prompt.compile().getPositive().equals("a red mug, on a bench") && prompt.getIndex().get(11).getGroup().equals("Test"),"prompt and group");
        check(g.add(StudioType.SUBJECT,0,0).compile().equals(g.compile()),"unused section");
        var preview=g.remove(10).add(StudioType.PREVIEW,0,0).connect(9,10,"images");
        check(!pipeline(round(preview)).getSave(),"preview");
        var photo=toPhoto(g);
        var image=photo.getNodes().stream().filter(n->n.getKind()==StudioType.PHOTO).findFirst().get();
        photo=round(set(photo,image,"photo","a".repeat(64)));
        check(pipeline(photo).getLoad()!=null && pipeline(photo).getStages().size()==1,"image input");
        var mask=insertImage(photo,StudioType.PAINT);
        try{pipeline(mask);throw new AssertionError("blank mask");}catch(IllegalArgumentException ex){}
        mask=set(mask,mask.getNodes().getLast(),"mask","300,100,200,300,400");
        check(pipeline(round(insertImage(insertImage(mask,StudioType.EXTEND),StudioType.DETAIL))).getStages().size()==4,"edits");
        String word=expandChoices("{a|b}",42);
        check(Set.of("a","b").contains(word)&&word.equals(expandChoices("{a|b}",42)),"seeded choices");
        System.out.println("Multi-sampler, refine, upscale, reroute, groups, prompt, preview, photo, mask, outpaint and detail graph checks passed.");
    }
    static void writeExamples(StudioGraph g, StudioPlan p,String[] args)throws Exception{
        var c=StudioGraph.Companion;
        var photo=toPhoto(g);
        var clean=photo.remove(7).arrange();
        for(int id:new int[]{11,12,3}){
            var part=clean.getIndex().get(id);
            clean=clean.replace(part.copy(id,part.getKind(),0f,id==11?535f:id==12?700f:875f,part.getParams(),part.getIns(),260f,0f,false,"",0));
        }
        var output=clean.getIndex().get(10);
        clean=clean.replace(output.copy(10,output.getKind(),output.getX(),output.getY(),Map.of("prefix","Studio_Img2Img"),output.getIns(),260f,0f,false,"",0));
        var dir=Files.createDirectories(Path.of(args[1]));
        var paired=g;
        var pos=paired.getIndex().get(5);
        paired=paired.replace(pos.copy(5,pos.getKind(),pos.getX(),pos.getY(),Map.of("text",p.getPositive()),pos.getIns(),260f,0f,false,"",0));
        var adapter=paired.getIndex().get(4);
        var values=new LinkedHashMap<>(adapter.getParams());values.put("strength","0.7");
        paired=paired.replace(adapter.copy(4,adapter.getKind(),adapter.getX(),adapter.getY(),values,adapter.getIns(),260f,0f,false,"",0));
        check(round(paired).compile().getSpeed()==0.7 && round(paired).compile().getPositive().equals(p.getPositive()),"match SFT to Base");
        Files.writeString(dir.resolve("MOSS-SFT-Comparison.json"),new org.json.JSONObject(paired.json()).toString(2));
        Files.writeString(dir.resolve("MOSS-Text-to-Image.json"),new org.json.JSONObject(g.json()).toString(2));
        Files.writeString(dir.resolve("MOSS-High-Res-Refine.json"),new org.json.JSONObject(round(insertImage(g,StudioType.REFINE)).json()).toString(2));
        var path=dir.resolve("MOSS-Image-to-Image.json");
        Files.writeString(path,new org.json.JSONObject(clean.json()).toString(2));
        var reopened=c.read(Files.readString(path)).upgradeLayout();
        var load=reopened.getIndex().get(11);
        var ready=set(reopened,load,"photo","b".repeat(64));
        check(pipeline(ready).getLoad()!=null && pipeline(ready).getSave() && pipeline(ready).getStages().size()==1 && ready.compile().getSpeed()==1,"transfer file");
        System.out.println("Reopened image-to-image template and validated graph after simulated photo selection.");
    }
}

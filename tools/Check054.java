import com.abrah.nightmare.*;
import static com.abrah.nightmare.StudioPipelineKt.*;
import java.nio.file.*;
import java.util.*;
import org.json.JSONObject;

class Check054 {
    static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    static StudioGraph set(StudioGraph g,int id,String key,String value){
        var n=g.getIndex().get(id);
        var p=new LinkedHashMap<>(n.getParams());p.put(key,value);
        return g.replace(n.copy(id,n.getKind(),n.getX(),n.getY(),p,n.getIns(),n.getWidth(),n.getExtra(),n.getCollapsed(),n.getGroup(),n.getTint()));
    }
    static void reject(StudioGraph g,String reason){
        try{g.compile();throw new AssertionError(reason);}
        catch(IllegalArgumentException e){check(e.getMessage().contains(reason),e.toString());}
    }
    static void save(StudioGraph g,Path root,String name)throws Exception{
        String data=new JSONObject(g.arrange().json()).toString(2);
        var restored=StudioGraph.Companion.read(data);
        if(name.contains("Reference"))restored=set(restored,11,"photo","a".repeat(64));
        var p=pipeline(restored);
        if(name.contains("Reference"))check(p.getReference()!=null,"reference lost");
        else check(g.compile().equals(p.getFirst()),name);
        if(name.contains("Chain"))check(p.getContinuations().size()==1 && p.getContinuations().get(0).getFirst()==43,"pass lost");
        if(name.contains("Neural"))check(p.getStages().get(0).getNode().getParams().get("filter").equals("Neural"),"filter lost");
        if(root!=null)Files.writeString(root.resolve(name+".json"),data);
    }
    public static void main(String[] args)throws Exception{
        var root=args.length==0?null:Files.createDirectories(Path.of(args[0]));
        var g=StudioGraph.Companion.starter(new PocketComfy.Plan("A red fox wearing a teal scarf beside a brass lantern in a snowy pine forest at dawn, soft warm light, wildlife photograph.",512,512,42));
        var a=set(set(g,6,"text","blown highlights, harsh contrast, oversaturation"),8,"rescale","0.5");
        check(a.compile().getRescale()==0.5 && a.compile().getSpeed()==1,"speed/rescale");
        save(a,root,"MOSS-4step-Rescale");
        var up=set(insertImage(a,StudioType.UPSCALE),11,"filter","Neural");
        reject(set(up,11,"scale","4"),"Neural");
        save(up,root,"MOSS-4step-Neural-2x");
        var chain=set(nextSampler(g),11,"seed","43");
        reject(set(chain,11,"cfg","1.8"),"share");
        check(set(chain,8,"batch","2").batch().getFirst().size()==2,"chain batch");
        reject(set(chain,11,"batch","2"),"first KSampler");
        save(chain,root,"MOSS-Latent-Chain");
        var ref=g.add(StudioType.PHOTO,50f,1150f).connect(11,8,"reference");
        save(ref,root,"MOSS-Reference");
        check(pipeline(nextSampler(set(ref,11,"photo","c".repeat(64)))).getReference()!=null,"reference chain");
        for(String name:List.of("MOSS-Image-SFT-Q4_K_M.gguf","MOSS-Image-SFT-Q5_K_M.gguf")){
            var k=set(g,1,"model",name);
            check(StudioGraph.Companion.read(k.json()).compile().getParts().get("model").equals(name),"K quant");
        }
        var classic=set(g,1,"model","local.safetensors");
        reject(classic,"Bypass all");
        check(set(set(classic,4,"enabled","off"),8,"steps","20").compile().getSteps()==20,"classic");
        var boxes=StudioRegionsKt.alignRegions("",512,768,"Columns");
        check(MossLayout.INSTANCE.read(boxes).getBoxes().get(1).getX1()==0.5,"regions");
        System.out.println("PASS 054 graph, rescale, neural, chained latents, reference, CPU formats and regions");
    }
}

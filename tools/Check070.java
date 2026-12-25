import com.abrah.nightmare.*;
import static com.abrah.nightmare.StudioPipelineKt.*;
import java.nio.file.*;
import java.util.*;
import org.json.JSONObject;

class Check070 {
    static Path root;
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static StudioGraph set(StudioGraph g,int id,String key,String value){
        var n=g.getIndex().get(id);
        var p=new LinkedHashMap<>(n.getParams());p.put(key,value);
        return g.replace(n.copy(id,n.getKind(),n.getX(),n.getY(),p,n.getIns(),n.getWidth(),n.getExtra(),n.getCollapsed(),n.getGroup(),n.getTint()));
    }
    static StudioGraph save(StudioGraph g,String name)throws Exception{
        var text=new JSONObject(g.arrange().json()).toString(2);
        var restored=StudioGraph.Companion.read(text);
        if(root!=null)Files.writeString(root.resolve(name+".json"),text);
        return restored;
    }
    public static void main(String[] args)throws Exception{
        root=args.length>0?Files.createDirectories(Path.of(args[0])):null;
        var g=StudioGraph.Companion.starter(new PocketComfy.Plan("A red fox in a knitted teal scarf beside a brass lantern in a snowy pine forest at dawn, individual hairs catching the golden light, soft snowflakes, wildlife photograph.",896,1344,42));
        var up=insertImage(g,StudioType.UPSCALE);
        up=set(set(set(up,11,"keepOriginal","on"),11,"filter","Neural"),11,"device","GPU test");
        var gpu=save(up,"01-Neural-GPU-test");
        check(pipeline(gpu).getStages().get(0).getNode().value("device").equals("GPU test"),"gpu");
        var cpu=save(set(set(up,11,"device","CPU"),11,"filter","Real-ESRGAN"),"02-Real-ESRGAN-original-and-2x");
        check(cpu.getIndex().get(11).value("keepOriginal").equals("on"),"keep");
        var regional=set(g,5,"text","Two distinct animals sitting side by side in an open snowy meadow, golden morning light, wide wildlife photograph.");
        regional=set(set(regional,7,"width","1024"),7,"height","640");
        regional=set(StudioRegionsKt.appendRegion(regional),11,"phrase","One ginger tabby cat wearing a blue scarf");
        regional=set(StudioRegionsKt.appendRegion(regional),12,"phrase","One white rabbit wearing a red scarf");
        var layout=save(regional,"03-Two-subjects").compile().getLayout();
        check(layout.contains("rabbit")&&layout.contains("tabby"),"regions");
        var photo=new StudioGraph(List.of(new StudioNode(1,StudioType.PHOTO,0,0),new StudioNode(2,StudioType.CUTOUT,0,220),new StudioNode(3,StudioType.SAVE,0,500))).connect(1,2,"image").connect(2,3,"images");
        var matte=save(photo,"04-Transparent-background");
        check(pipeline(set(matte,1,"photo","a".repeat(64))).getStages().size()==1,"cutout");
        var bg=new StudioGraph(List.of(new StudioNode(1,StudioType.PHOTO,0,0),new StudioNode(2,StudioType.BACKDROP,0,220),new StudioNode(3,StudioType.SAVE,0,500),new StudioNode(4,StudioType.PHOTO,350,0))).connect(1,2,"image").connect(2,3,"images").connect(4,2,"background");
        bg=save(bg,"05-Replace-background");
        check(pipeline(set(set(bg,1,"photo","a".repeat(64)),4,"photo","b".repeat(64))).getStages().get(0).getNode().value("photo").equals("b".repeat(64)),"background");
        if(root!=null){
            var macro=StudioMacro.Companion.parse(Files.readString(root.resolve("Clean-detail.node.json")));
            check(pipeline(macro.insert(g)).getStages().size()==2,"macro");
            check(StudioManagerKt.parsePack(Files.readString(root.resolve("Base.studiopack.json"))).size()==2,"pack");
            try{StudioManagerKt.parsePack(Files.readString(root.resolve("Base.studiopack.json")).replace("MOSS-Image","../MOSS-Image"));throw new AssertionError("pack traversal");}catch(IllegalArgumentException expected){}
        }
        String api="""
        {"1":{"class_type":"CheckpointLoaderSimple","inputs":{"ckpt_name":"tiny.safetensors"}},
        "2":{"class_type":"Reroute","inputs":{"input":["1",0]}},
        "3":{"class_type":"CLIPTextEncode","inputs":{"text":"a red fox"}},
        "4":{"class_type":"EmptyLatentImage","inputs":{"width":512,"height":512}},
        "5":{"class_type":"KSamplerAdvanced","inputs":{"noise_seed":221,"steps":20,"cfg":6,"sampler_name":"euler","scheduler":"normal","model":["2",0],"positive":["3",0],"latent_image":["4",0],"start_at_step":0,"end_at_step":10000,"add_noise":"enable","return_with_leftover_noise":"disable"}},
        "6":{"class_type":"VAEDecode","inputs":{"samples":["5",0]}},
        "7":{"class_type":"ImageScaleBy","inputs":{"image":["6",0],"scale_by":2,"upscale_method":"nearest-exact"}},
        "8":{"class_type":"PreviewImage","inputs":{"images":["7",0]}}}
        """;
        var desk=pipeline(StudioGraph.Companion.read(api));
        check(desk.getFirst().getSpeed()==0 && desk.getFirst().getSeed()==221 && !desk.getSave() && desk.getStages().size()==1,"advanced");
        try{StudioGraph.Companion.read(api.replace("[\"1\",0]","[\"2\",0]"));throw new AssertionError("cycle");}catch(IllegalArgumentException expected){}
        System.out.println("070 workflows, region prompts, graphics options, packs, macro and desktop conversions passed");
    }
}
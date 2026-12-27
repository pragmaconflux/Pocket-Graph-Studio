import com.abrah.nightmare.*;
import static com.abrah.nightmare.StudioPipelineKt.*;
import java.nio.file.*;
import java.util.*;
import org.json.JSONObject;

class Check060 {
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
        var u=insertImage(g,StudioType.UPSCALE).add(StudioType.SUPER,50,1700).connect(12,11,"upscale_model");
        for(String kind:List.of("Real-ESRGAN","Neural")){
            var t=save(set(set(u,12,"upscaler",kind),10,"prefix",kind),"Compare-"+kind+"-2x");
            var p=pipeline(t);
            check(p.getFirst().getWidth()==896 && p.getFirst().getHeight()==1344 && p.getFirst().getSeed()==42 && p.getStages().get(0).getNode().value("filter").equals(kind),"upscale loader");
        }
        var portrait=set(set(set(g,5,"text","A full length portrait of an adult violinist in a dark green jacket on an outdoor stage, visible hands, natural afternoon light, photograph."),7,"width","512"),7,"height","768");
        var auto=set(set(insertImage(portrait,StudioType.DETAIL),11,"detect","Both"),11,"target","All");
        check(pipeline(save(auto,"Automatic-detail")).getStages().size()==1,"detail");
        var refine=set(set(insertImage(set(set(g,7,"width","512"),7,"height","768"),StudioType.REFINE),11,"filter","Neural"),11,"sharpen","0.2");
        check(pipeline(save(refine,"Refine-Neural")).getStages().size()==1,"refine");
        var refs=g;
        for(int i=0;i<3;i++){
            int n=11+i*2;
            refs=refs.add(StudioType.PHOTO,40,1500+300*i).add(StudioType.GUIDE,360,1500+300*i).connect(n,n+1,"image").connect(n+1,8,i==0?"reference":"reference_"+(i+1));
            refs=set(refs,n+1,"influence",i==0?"1":"0.5");
            if(i==1)save(set(refs,11,"photo",""),"Two-references");
            refs=set(refs,n,"photo",String.valueOf(i).repeat(64));
        }
        var round=StudioGraph.Companion.read(refs.json());
        check(pipeline(round).getGuides().size()==3 && pipeline(set(round,12,"influence","0")).getGuides().size()==2,"reference controls");
        try{pipeline(set(round,14,"influence","2"));throw new AssertionError("unsafe strength");}catch(IllegalArgumentException expected){}
        String adapter="moss_image_sft_pose_control_lora.safetensors";
        var pose=set(set(set(set(portrait,4,"lora",adapter),8,"steps","30"),8,"cfg","4"),8,"scheduler","simple").add(StudioType.PHOTO,0,1440).add(StudioType.POSE,340,1440).connect(11,12,"image").connect(12,8,"reference");
        var skeleton=save(pose,"MOSS-Pose");
        check(pipeline(set(skeleton,11,"photo","a".repeat(64))).getGuides().get(0).getParams().containsKey("threshold"),"pose");
        if(root!=null){
            int layers=new StudioWeights(Files.readString(Path.of("app/src/main/assets/studio-moss-shapes.json"))).lora(root.resolve("Optional-Pose/"+adapter).toFile());
            System.out.println("Pose projections "+layers);
            check(layers==246,"adapter");
        }
        var sd=set(set(set(set(g,7,"height","896"),1,"model","test.safetensors"),4,"enabled","off"),8,"steps","24").add(StudioType.PHOTO,0,1400).add(StudioType.CONTROL,300,1400).connect(11,12,"image").connect(12,8,"reference");
        check(pipeline(set(set(sd,11,"photo","b".repeat(64)),12,"control","c".repeat(64))).getGuides().size()==1,"sd control");
        var custom=new StudioPreset("Crisp detail",StudioType.SHARP,Map.of("sharpen","0.40","radius","2"));
        check(StudioPreset.Companion.parse(custom.json()).equals(custom),"preset");
        if(root!=null)Files.writeString(root.resolve("Custom-node-Crisp.json"),custom.json());
        var desk=new JSONObject(set(set(set(g,6,"text","haze"),8,"cfg","2.5"),8,"steps","18").json());
        desk.remove("extra");
        var converted=StudioGraph.Companion.read(desk.toString()).compile();
        check(converted.getSteps()==18 && converted.getCfg()==2.5 && converted.getNegative().equals("haze") && converted.getSpeed()==0,"desktop");
        var tokens=new StudioVocabulary(Files.readString(Path.of("app/src/main/assets/studio60/t5.json"))).encode("a red fox in a snowy forest");
        check(Arrays.equals(tokens,new long[]{3,9,1131,3,20400,16,3,9,2983,63,5827,1}),"T5 tokens");
        check(StudioWriter.INSTANCE.preserve("a red fox","a sand castle",()->"soft light").equals("a red fox, soft light"),"dropped keyword");
        check(StudioWriter.INSTANCE.preserve("city, rain, neon","a city with rain and neon",()->null).equals("a city with rain and neon"),"safe rewrite");
        System.out.println("PASS 060 loader, refinement, references, controls, preset, desktop and T5");
    }
}

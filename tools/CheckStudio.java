import com.abrah.nightmare.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;

class CheckStudio {
    static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }
    static void reject(Runnable action) {
        try { action.run(); throw new AssertionError("Bad graph accepted"); }
        catch (IllegalArgumentException | IllegalStateException expected) {}
    }
    static StudioGraph set(StudioGraph g, int id, String key, String value) {
        var n = g.getIndex().get(id);
        var p = new LinkedHashMap<>(n.getParams());
        p.put(key,value);
        return g.replace(n.copy(id,n.getKind(),n.getX(),n.getY(),p,n.getIns(),n.getWidth(),n.getExtra(),n.getCollapsed()));
    }
    public static void main(String[] args) throws Exception {
        var c = StudioGraph.Companion;
        String prompt = "a red fox sitting in a snowy pine forest at dawn, soft light, photograph";
        var g = c.starter(new PocketComfy.Plan(prompt,512,512,42));
        var plan = g.compile();
        check(plan.getPositive().equals(prompt) && plan.getSpeed()==1.0 && plan.getSteps()==8
                && plan.getCfg()==1.0 && plan.getSeed()==42 && plan.getScheduler().equals("euler"),"Preset changed");
        String json = new JSONObject(g.json()).toString(2);
        var copy = c.read(json);
        check(copy.compile().equals(plan) && copy.getNodes().size()==10, "Round trip");
        for (var n : g.getNodes()) {
            var other = copy.getIndex().get(n.getId());
            check(other.getIns().equals(n.getIns()) && other.getKind()==n.getKind()
                && Math.abs(n.getX()-other.getX())<.01 && Math.abs(n.getY()-other.getY())<.01, "Position or wiring");
        }
        check(new JSONObject(json).getJSONArray("links").length()==10,"links");
        reject(() -> g.connect(4,4,"model"));
        reject(() -> g.connect(3,8,"model"));
        reject(() -> g.remove(2).compile());
        reject(() -> g.remove(3).compile());
        reject(() -> g.remove(9).compile());
        reject(() -> set(g,7,"width","700").compile());
        reject(() -> set(g,4,"lora","../bad.safetensors").compile());
        check(g.connect(1,8,"model").compile().getSpeed()==0.0,"Speed bypass");
        check(set(g,4,"strength","0.7").compile().getSpeed()==0.7,"Speed weight");
        var chain = set(g.add(StudioType.LORA,0,1200),11,"lora","style.safetensors")
            .connect(4,11,"model").connect(11,8,"model");
        check(c.read(chain.json()).compile().getAdapters().size()==1,"Additional LoRA");
        var large = set(set(g,7,"width","1024"),7,"height","1024");
        check(c.read(large.json()).compile().getWidth()==1024,"Resolution");
        check(c.read(Files.readString(Path.of(args[0]))).compile().getWidth()==1024, "Official template conversion");
        check(chain.arrange().compile().equals(chain.compile()), "Arrange changed wiring or settings");
        for (var a:g.getNodes()) for (var b:g.getNodes()) {
            if (a.getId()!=b.getId() && a.getX()==b.getX() && a.getY()<=b.getY()) {
                check(a.getY()+a.getHeight()+40<=b.getY(),"No room for wire");
            }
        }
        for (var a:g.getNodes()) {
            check(a.fieldAt(20)==null,"Title should open node editor");
            if (Set.of(StudioType.MODEL,StudioType.CLIP,StudioType.VAE).contains(a.getKind())) continue;
            int i=0;
            for (var key : a.getParams().keySet()) {
                check(key.equals(a.fieldAt(a.getFieldTop()+34*i+12)),"Field hit test: "+key);
                i++;
            }
        }
        check(g.getIndex().get(10).fieldAt(130)==null,"Preview opens result");
        check(g.getIndex().get(5).fieldAt(146).equals("text"),"Multiline field");
        reject(()->c.validateField("cfg","NaN"));
        reject(()->c.validateField("seed","-1"));
        reject(()->c.validateField("steps","55"));
        reject(()->c.validateField("strength","-3"));
        reject(()->c.validateField("prefix","../bad"));
        if (args.length>2) {
            var legacy=c.read(Files.readString(Path.of(args[2])));
            check(legacy.compile().equals(legacy.upgradeLayout().compile()),"Legacy data lost");
            check(legacy.upgradeLayout().getIndex().get(2).getY()==0,"Legacy layout not upgraded");
            var n=legacy.getIndex().get(1);
            var moved=legacy.replace(n.copy(1,n.getKind(),23,47,n.getParams(),n.getIns(),260f,0f,false));
            check(moved.upgradeLayout().equals(moved),"Manual layout changed");
        }
        var huge=set(set(g,7,"width","2048"),7,"height","2048");
        check(c.read(huge.json()).compile().getWidth()==2048,"Resolution 2048");
        reject(()->set(g,7,"width","2112").compile());
        var three=set(set(g,8,"after","increment"),8,"batch","3");
        var jobs=c.read(three.json()).batch();
        check(jobs.getFirst().size()==3 && jobs.getFirst().get(2).compile().getSeed()==44 &&
            jobs.getSecond().compile().getSeed()==45, "Increment");
        check(set(three,8,"after","decrement").batch().getSecond().compile().getSeed()==39,"Decrement");
        check(set(three,8,"after","fixed").batch().getSecond().compile().getSeed()==42,"Fixed");
        check(set(three,8,"after","randomize").batch().getSecond().compile().getSeed()>0,"Random");
        check(set(three,8,"seed","2147483647").batch().getFirst().get(1).compile().getSeed()==1,"Wrap");
        var node=g.getIndex().get(8);
        var resized=g.replace(node.copy(8,node.getKind(),node.getX(),node.getY(),node.getParams(),node.getIns(),340f,75f,true));
        var restored=c.read(resized.json()).getIndex().get(8);
        check(restored.getCollapsed() && restored.getWidth()==340f && restored.getExtra()==75f && restored.getHeight()==36f,"Node geometry");
        check(g.duplicate(4).getNodes().size()==11 && g.duplicate(4).compile().equals(plan),"Duplicate");
        var img=new java.awt.image.BufferedImage(4,4,java.awt.image.BufferedImage.TYPE_INT_ARGB);
        var bytes=new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img,"png",bytes);
        for (boolean embed:new boolean[]{true,false}) {
            var png=new java.io.ByteArrayOutputStream();
            var metadata=embed?new PngInfo.Info("","",json):null;
            try(var stream=PngInfo.INSTANCE.wrap(png,metadata)) {stream.write(bytes.toByteArray());}
            var tags=PngInfo.INSTANCE.read(new java.io.ByteArrayInputStream(png.toByteArray()));
            check(embed? json.equals(tags.get("workflow")):tags.isEmpty(),"PNG workflow privacy");
            check(javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png.toByteArray())).getWidth()==4,"PNG integrity");
        }
        Path dir=Files.createTempDirectory(Path.of(args[1]).getParent(),"studio-tests-");
        var previous=new JSONObject(g.json());
        for(int i=0;i<previous.getJSONArray("nodes").length();i++) {
            var obj=previous.getJSONArray("nodes").getJSONObject(i);
            obj.remove("studioWidth");
            obj.remove("studioExtra");
            obj.remove("studioBatch");
            if(obj.getInt("id")>=9){
                var pos=obj.getJSONArray("pos");
                pos.put(1,pos.getDouble(1)-68*1.4);
            }
        }
        var old=c.read(previous.toString()).upgradeLayout();
        check(old.getIndex().get(9).getY()==g.getIndex().get(9).getY(),"0.3.1 node overlap");
        var draft=dir.resolve("draft.json");
        var backup=dir.resolve("backup.json");
        Files.writeString(draft,"{broken");
        Files.writeString(backup,large.json());
        check(StudioJobs.INSTANCE.recover(draft.toFile(),backup.toFile()).compile().equals(large.compile()),"Backup recovery");
        Files.writeString(draft,huge.json());
        check(StudioJobs.INSTANCE.recover(draft.toFile(),backup.toFile()).compile().equals(huge.compile()),"Primary recovery");
        Files.delete(draft);
        Files.delete(backup);
        var wan=WanGraph.INSTANCE;
        var template=wan.starter();
        check(template.getVideo() && template.getNodes().size()==10,"Missing Wan nodes");
        var starterPlan=wan.compile(c.read(template.json()));
        check(starterPlan.getSeconds()==1 && starterPlan.getWidth()==320 && starterPlan.getHeight()==320
              && starterPlan.getAdapters().isEmpty() && starterPlan.getSeed()==42,"Wan defaults");
        check(template.arrange().equals(template),"Wan arrange");
        for (var n : template.getNodes()) {
            int id=n.getId();
            reject(()->wan.compile(template.remove(id)));
        }
        check(wan.compile(template.connect(3,8,"model").remove(4)).equals(starterPlan),"Wan LoRA bypass");
        reject(()->wan.compile(template.connect(7,9,"samples")));
        reject(()->template.add(StudioType.MODEL,0,0));
        reject(()->wan.compile(set(template,7,"seconds","0")));
        reject(()->wan.compile(set(template,7,"size","2048x2048")));
        reject(()->wan.compile(set(template,4,"lora",PocketComfy.SPEED)));
        reject(()->c.read(set(template,8,"steps","30").json()));
        var selected=set(set(set(set(set(template,2,"source","content://selected/photo"),7,"seconds","3"),
            7,"size","832x480"),8,"seed","999"),4,"lora","test-wan.safetensors");
        check(!selected.json().contains("content://"),"Leaked photo path");
        reject(()->wan.compile(c.read(selected.localJson())));
        var chosen=wan.compile(c.readLocal(selected.localJson()));
        check(chosen.getSource().equals("content://selected/photo") && chosen.getWidth()==832
            && chosen.getHeight()==480 && chosen.getSeconds()==3 && chosen.getSeed()==999
            && chosen.getAdapters().size()==1,"Local Wan round trip");
        var customJob=StudioJobs.INSTANCE.video(chosen.getSource(),chosen.getMotion(),chosen.getSeconds(),
            chosen.getWidth(),chosen.getHeight(),chosen.getSeed(),chosen.getAdapters());
        var params=customJob.getGraph().getNodes().get(2).getParams();
        check(params.get("seed").equals("999") && params.get("width").equals("832")
            && params.toString().contains("test-wan.safetensors"),"Wan native job values");
        var videoLibrary=new StudioLibrary(dir.toFile());
        videoLibrary.save("Clip",selected,false);
        check(wan.compile(videoLibrary.open("Clip")).equals(chosen),"Saved Wan");
        videoLibrary.delete("Clip");
        Files.writeString(draft,g.json());
        Files.writeString(backup,selected.localJson());
        check(wan.compile(StudioJobs.INSTANCE.recoverMode(draft.toFile(),backup.toFile(),true)).equals(chosen),"Mode recovery");
        Files.delete(draft);
        Files.delete(backup);
        Files.writeString(Path.of(args[1]).resolveSibling("PocketGraph-Wan-I2V.json"),template.json()+System.lineSeparator());
        System.out.println("Passed Wan graph routing, loader validation, export privacy, named saves and native seed/adapter settings.");
        var video=StudioJobs.INSTANCE.video("content://selected/photo","Movement",1,320,320);
        var vn=video.getGraph().getNodes();
        check(vn.size()==4 && vn.get(1).getParams().get("uri").equals("content://selected/photo")
              && vn.get(0).getParams().get("prompt").equals("Movement")
              && vn.get(2).getType().equals("wan.sample")
              && vn.get(2).getParams().get("seconds").equals("1")
              && vn.get(2).getParams().get("width").equals("320")
              && vn.get(2).getInputs().get("image").toString().equals("image")
              && vn.get(3).getInputs().get("media").toString().equals("video:video"),"Image to video connections");
        reject(()->StudioJobs.INSTANCE.video("","movement",1,320,320));
        System.out.println("Passed draft recovery, 0.3.1 layout migration, seed modes, 2048 settings, PNG privacy and Wan graph tests.");
        var lib = new StudioLibrary(dir.toFile());
        lib.save("Fox",g,false);
        reject(()->lib.save("Fox",large,false));
        reject(()->lib.save("../invalid",large,true));
        check(lib.open("Fox").compile().equals(plan),"Named workflow changed");
        lib.save("Fox",large,true);
        check(lib.open("Fox").compile().equals(large.compile()),"Replace workflow");
        check(lib.names().equals(List.of("Fox")),"Extra files in workflow list");
        lib.rename("Fox","Moved");
        check(lib.open("Moved").compile().equals(large.compile()),"Rename");
        lib.delete("Moved");
        check(lib.names().isEmpty(),"Delete");
        Files.delete(dir);
        System.out.println("Studio 0.3.3 checks passed: arrangement, fields, validation and named saves.");
        Files.writeString(Path.of(args[1]),json+System.lineSeparator());
        System.out.println("Studio checks passed: 10 nodes, 10 wires, model routing, LoRA weights, stacking, bypass, invalid graphs, template import, positions, JSON round trip.");
    }
}

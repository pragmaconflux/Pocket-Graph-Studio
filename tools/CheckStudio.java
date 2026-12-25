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
        return g.replace(n.copy(id,n.getKind(),n.getX(),n.getY(),p,n.getIns(),n.getWidth(),n.getExtra(),n.getCollapsed(),n.getGroup(),n.getTint()));
    }
    public static void main(String[] args) throws Exception {
        var startup=StudioStartup.INSTANCE;
        String stopped="the backend exited before serving. Its output follows";
        var logs=List.of("running: NPU", "cannot open /data/user/0/example/tokenizer.json (errno 13)", "[exited 1]");
        String issue=stopped;
        for(var line:List.of("  | [exited 1]","  | exec: /private/file","  | route: NPU, INT8 HMX (Auto)"))
            issue=startup.record(issue,line);
        check(stopped.equals(issue),"drained log overwrote primary cause");
        var failure=startup.describe(issue,null,logs);
        check(failure.getFirst().contains("cannot open") && failure.getFirst().contains("exit 1") &&
            !failure.getFirst().contains("/data/"),"native error");
        check(failure.getSecond().contains("tokenizer.json") && failure.getSecond().contains("code=13") &&
            !failure.getSecond().contains("example"),"redacted diagnostic");
        var preflight=startup.describe("start failed. bad pack","old message",logs);
        check(preflight.getFirst().equals("bad pack") && !preflight.getSecond().contains("exit="),"stale launch");
        System.out.println("Studio launch diagnostics and redaction passed.");
        var keys=StudioKeys.INSTANCE;
        check("queue".equals(keys.command(android.view.KeyEvent.KEYCODE_ENTER,true,false,false)),"Ctrl Enter");
        check("redo".equals(keys.command(android.view.KeyEvent.KEYCODE_Z,true,true,false)),"Ctrl Shift Z");
        check("stop".equals(keys.command(android.view.KeyEvent.KEYCODE_ESCAPE,false,true,false)),"Shift Escape");
        check("panUp".equals(keys.command(android.view.KeyEvent.KEYCODE_DPAD_UP,false,true,false)),"Shift Up");
        check("duplicate".equals(keys.command(android.view.KeyEvent.KEYCODE_D,true,false,false)),"Duplicate");
        check("paste".equals(keys.command(android.view.KeyEvent.KEYCODE_V,true,false,false)),"Paste");
        check(keys.command(android.view.KeyEvent.KEYCODE_A,true,false,false)==null,"Unrecognized shortcut");
        check(!keys.repeatable("queue") && !keys.repeatable("delete") && keys.repeatable("right"),"Keyboard repeat");
        System.out.println("Keyboard shortcuts and repeat handling passed.");
        var c = StudioGraph.Companion;
        String prompt = "a red fox sitting in a snowy pine forest at dawn, soft light, photograph";
        var g = c.starter(new PocketComfy.Plan(prompt,512,512,42));
        var plan = g.compile();
        check(plan.getPositive().equals(prompt) && plan.getSpeed()==1.0 && plan.getSteps()==4
                && plan.getCfg()==1.25 && plan.getSeed()==42 && plan.getScheduler().equals("euler"),"Preset changed");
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
        var inserted=g.insertLora(0,0);
        check(inserted.compile().equals(plan),"Cancelled insert changed render");
        check(inserted.getIndex().get(8).getIns().get("model")==11,"Insert before sampler");
        var custom=set(set(set(inserted,11,"lora","Snapshot-Photo-v15.safetensors"),11,"strength","0.5"),11,"enabled","on");
        var enabled=c.read(custom.json()).compile();
        check(enabled.getSpeed()==1.0 && enabled.getAdapters().size()==1 &&
            enabled.getAdapters().get(0).getSecond()==0.5,"Independent speed and style");
        var disabled=c.read(set(custom,11,"enabled","off").json());
        check(disabled.compile().equals(plan) && disabled.getIndex().get(11).value("strength").equals("0.5"),"Bypass lost settings");
        check(custom.remove(11).compile().equals(plan),"Delete broke chain");
        var bypass=set(custom,4,"enabled","off");
        check(bypass.compile().getSpeed()==0 && bypass.compile().getAdapters().size()==1,"Speed bypass");
        reject(()->set(inserted,11,"enabled","on").compile());
        var many=set(set(set(custom.insertLora(0,0),12,"lora","style2.safetensors"),12,"strength","-0.35"),12,"enabled","on");
        var ordered=c.read(many.json()).compile().getAdapters();
        check(ordered.size()==2 && ordered.get(0).getSecond()==0.5 && ordered.get(1).getSecond()==-0.35,"LoRA order or strength");
        var alt=set(set(set(bypass,1,"model","MOSS-Image-Base-Q4_0.gguf"),2,"encoder","Huihui-Qwen3.5-9B-abliterated.i1-Q4_0.gguf"),3,"vae","alternate.safetensors");
        check(c.read(alt.json()).compile().getParts().size()==3 && alt.compile().equals(c.read(alt.json()).compile()),"Model choices round trip");
        reject(()->set(alt,4,"enabled","on").compile());
        reject(()->set(alt,1,"model","../bad.gguf").compile());
        reject(()->set(alt,3,"vae","../bad.safetensors").compile());
        var twoEncoders=alt.add(StudioType.CLIP,0,1500).connect(12,6,"clip");
        reject(()->twoEncoders.compile());
        if(args.length>=5) {
            var w=new StudioWeights(Files.readString(Path.of("app/src/main/assets/studio-moss-shapes.json")));
            var root=Path.of(args[3]);
            var stock=root.resolve("MOSS-S24-4step");
            var speed=stock.resolve("moss_sft_4step_rank_64_lora.safetensors").toFile();
            var style=root.resolve("Studio-Models/LoRAs/Snapshot-Photo-v15.safetensors").toFile();
            var v=stock.resolve("vae.safetensors").toFile();
            check(w.lora(speed)==252 && w.lora(style)==269,"Real LoRA projection count");
            w.vae(v);
            reject(()->w.lora(v));
            reject(()->w.vae(style));
            var test=set(set(set(custom,4,"strength","0.7"),5,"text",
                    "photo. A red fox looking over its shoulder next to a blue camping tent in a snowy pine forest, early morning light."),10,"prefix","Snapshot").arrange();
            var path=Path.of(args[4]);
            Files.writeString(path,new JSONObject(test.json()).toString(2));
            check(c.read(Files.readString(path)).compile().equals(test.compile()),"Snapshot workflow");
            System.out.println("Passed stock + alternate adapters, VAE, component selection, graph ordering and bypass.");
        }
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
            var moved=legacy.replace(n.copy(1,n.getKind(),23,47,n.getParams(),n.getIns(),260f,0f,false,n.getGroup(),n.getTint()));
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
        var resized=g.replace(node.copy(8,node.getKind(),node.getX(),node.getY(),node.getParams(),node.getIns(),340f,75f,true,node.getGroup(),node.getTint()));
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
        System.out.println("Passed draft recovery, 0.3.1 layout migration, seed modes, 2048 settings, PNG privacy tests.");
        var exp = set(set(g,8,"cfg","1"),6,"text","snow").addSubtraction();
        var mixed = exp.compile();
        check(mixed.getSubtraction()==.15 && mixed.getNegative().equals("snow") &&
            mixed.getPositive().equals(prompt) && mixed.getCfg()==1.0,"Wrong subtraction inputs");
        check(c.read(exp.json()).compile().equals(mixed),"Subtraction JSON round trip");
        check(exp.arrange().compile().equals(mixed),"Arrange subtraction");
        check(exp.remove(11).compile().equals(set(set(g,8,"cfg","1"),6,"text","snow").compile()),"Bypass on deletion");
        check(g.addSubtraction().compile().equals(plan),"Empty negative must bypass subtraction");
        check(set(exp,11,"amount","0").compile().getSubtraction()==0,"Explicit zero must bypass");
        var high=set(exp,8,"cfg","2").compile();
        check(high.getSubtraction()==0 && high.getNegative().equals("snow"),"CFG negatives");
        reject(()->set(exp,11,"amount","NaN").compile());
        reject(()->set(exp,11,"amount","1.1").compile());
        reject(()->exp.connect(5,8,"negative").compile());
        reject(()->exp.remove(6).compile());
        var positioned = set(exp.addLayout(),12,"layout","{\"items\":[{\"box\":[0.1,0.2,0.7,0.8],\"caption\":\"fox\",\"label\":\"character\"}]}");
        check(positioned.compile().getSubtraction()==.15 && positioned.compile().getLayout().contains("fox"),"Layout with subtraction");
        check(c.read(positioned.json()).compile().equals(positioned.compile()),"Layout round trip");
        check(positioned.remove(12).compile().equals(exp.compile()),"Layout bypass");
        check(g.addLayout().addSubtraction().compile().equals(plan),"Reverse insertion order");
        var dpm=set(set(g,4,"enabled","off"),8,"sampler","dpm++2m_sde");
        check(dpm.json().contains("dpmpp_2m_sde") && c.read(dpm.json()).compile().equals(dpm.compile()),"Sampler alias");
        var lib = new StudioLibrary(dir.toFile());
        var legacy=new JSONObject(json);
        legacy.getJSONObject("extra").put("workflow","moss");
        check(c.read(legacy.toString()).compile().equals(plan),"0.3.3 MOSS migration");
        legacy.getJSONObject("extra").put("workflow","wan-i2v");
        reject(()->c.read(legacy.toString()));
        var legacyFile=dir.resolve("Legacy.json");
        Files.writeString(legacyFile, "{\"extra\":{\"workflow\":\"wan-i2v\"}}");
        check(lib.names().isEmpty(),"Non-image files in library");
        reject(()->lib.save("Legacy",g,true));
        Files.delete(legacyFile);
        System.out.println("Passed subtraction graph, 0.3.3 image migration tests.");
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
        System.out.println("Studio checks passed: arrangement, fields, validation and named saves.");
        Files.writeString(Path.of(args[1]),json+System.lineSeparator());
        System.out.println("Studio checks passed: 10 nodes, 10 wires, model routing, LoRA weights, stacking, bypass, invalid graphs, template import, positions, JSON round trip.");
    }
}

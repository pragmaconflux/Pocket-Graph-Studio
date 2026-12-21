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
        return g.replace(n.copy(id,n.getKind(),n.getX(),n.getY(),p,n.getIns()));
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
            var moved=legacy.replace(n.copy(1,n.getKind(),23,47,n.getParams(),n.getIns()));
            check(moved.upgradeLayout().equals(moved),"Manual layout changed");
        }
        Path dir=Files.createTempDirectory(Path.of(args[1]).getParent(),"studio-tests-");
        var lib = new StudioLibrary(dir.toFile());
        lib.save("Fox",g,false);
        reject(()->lib.save("Fox",large,false));
        reject(()->lib.save("../invalid",large,true));
        check(lib.open("Fox").compile().equals(plan),"Named workflow changed");
        lib.save("Fox",large,true);
        check(lib.open("Fox").compile().equals(large.compile()),"Replace workflow");
        check(lib.names().equals(List.of("Fox")),"Extra files in workflow list");
        Files.delete(dir.resolve("Fox.json"));
        Files.delete(dir);
        System.out.println("Studio 0.3.1 checks passed: arrangement, fields, validation and named saves.");
        Files.writeString(Path.of(args[1]),json+System.lineSeparator());
        System.out.println("Studio checks passed: 10 nodes, 10 wires, model routing, LoRA weights, stacking, bypass, invalid graphs, template import, positions, JSON round trip.");
    }
}

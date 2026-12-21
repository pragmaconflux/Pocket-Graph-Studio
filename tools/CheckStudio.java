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
        Files.writeString(Path.of(args[1]),json+System.lineSeparator());
        System.out.println("Studio checks passed: 10 nodes, 10 wires, model routing, LoRA weights, stacking, bypass, invalid graphs, template import, positions, JSON round trip.");
    }
}

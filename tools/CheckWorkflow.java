import com.abrah.nightmare.*;
import org.json.JSONObject;
import java.nio.file.*;
import java.util.*;

/** The published workflow: Detail, then High-res Refine, then Upscale. */
class CheckWorkflow {
    static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}
    static StudioNode at(StudioNode n,float y,Map<String,String> set,Map<String,Integer> ins){
        var params=new LinkedHashMap<>(n.getParams());params.putAll(set);
        var wires=new LinkedHashMap<>(n.getIns());wires.putAll(ins);
        return n.copy(n.getId(),n.getKind(),n.getX(),y,params,wires,n.getWidth(),n.getExtra(),n.getCollapsed(),n.getGroup(),n.getTint(),n.getPinned());
    }
    /** Adds the refine step to the 0.8.5 example. */
    static StudioGraph make(StudioGraph old){
        var decode=old.getIndex().get(9);
        var refine=new StudioNode(17,StudioType.REFINE,decode.getX(),2436,
            new LinkedHashMap<>(StudioType.REFINE.getDefaults()),Map.of("image",16,"settings",8),decode.getWidth(),0,false,"",0,true);
        refine=at(refine,2436,Map.of("filter","Neural","keepOriginal","on"),Map.of());
        var list=new ArrayList<>(old.getNodes());
        list.add(refine);
        return new StudioGraph(list)
            .replace(at(old.getIndex().get(14),2884,Map.of(),Map.of()))
            .replace(at(old.getIndex().get(15),2856,Map.of("keepOriginal","off"),Map.of("image",17)))
            .replace(at(old.getIndex().get(10),3192,Map.of(),Map.of()));
    }
    public static void main(String[] args)throws Exception{
        var old=StudioGraph.Companion.read(Files.readString(Path.of(args[0])));
        var g=StudioGraph.Companion.read(Files.readString(Path.of(args[1])));
        var refine=g.getIndex().get(17);
        check(refine.getKind()==StudioType.REFINE && refine.getIns().equals(Map.of("image",16,"settings",8)),"refine wiring");
        check(refine.value("scale").equals("1.5") && refine.value("denoise").equals("0.28") && refine.value("tile").equals("768")
            && refine.value("filter").equals("Neural"),"refine settings");
        check(g.getIndex().get(15).getIns().get("image")==17 && g.getIndex().get(10).getIns().get("images")==15,"output order");
        check(g.compile().equals(old.compile()),"same first pass");
        // Order and size as the app runs them.
        double size=1;var order=new ArrayList<StudioType>();
        for(var s:StudioPipelineKt.pipeline(g).getStages()){
            order.add(s.getNode().getKind());
            size*=Double.parseDouble(s.getNode().getParams().getOrDefault("scale","1"));
        }
        check(order.equals(List.of(StudioType.DETAIL,StudioType.REFINE,StudioType.UPSCALE)),"stages "+order);
        long side=(long)(g.compile().getWidth()*size);
        check(side==3072 && side*side<=9437184,"output "+side);
        for(var n:g.getNodes()){
            check(n.getPinned() && n.getX()%28==0 && n.getY()%28==0,"aligned "+n.getId());
            for(var m:g.getNodes())if(n.getId()!=m.getId())
                check(n.getX()+n.getWidth()<=m.getX() || m.getX()+m.getWidth()<=n.getX() ||
                      n.getY()+n.getHeight()<=m.getY() || m.getY()+m.getHeight()<=n.getY(),"overlap "+n.getId()+"/"+m.getId());
        }
        // Skipping the refine step goes straight from Detail to Upscale.
        var skipped=StudioPipelineKt.pipeline(StudioPipelineKt.toggleBypass(g,17)).getStages();
        check(skipped.size()==2 && skipped.get(1).getNode().getKind()==StudioType.UPSCALE,"bypass");
        check(StudioGraph.Companion.read(g.json()).equals(g),"round trip");
        System.out.println("Refine workflow: Detail, Refine 1.5x, Upscale 2x, "+side+" px");
    }
}
class MakeWorkflow {
    public static void main(String[] a)throws Exception{
        var g=CheckWorkflow.make(StudioGraph.Companion.read(Files.readString(Path.of(a[0]))));
        Files.writeString(Path.of(a[1]),new JSONObject(g.json()).toString(2)+"\n");
    }
}

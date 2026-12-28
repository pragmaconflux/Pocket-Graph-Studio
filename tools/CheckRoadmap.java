import com.abrah.nightmare.*;
import java.util.*;
import java.nio.file.*;
import static com.abrah.nightmare.StudioPipelineKt.*;
import static com.abrah.nightmare.StudioProjectsKt.*;

class CheckRoadmap {
    static void check(boolean result,String label){
        if(!result)throw new AssertionError(label);
    }
    static StudioGraph set(StudioGraph g,int id,String key,String value){
        var n=g.getIndex().get(id);
        var p=new LinkedHashMap<>(n.getParams());
        p.put(key,value);
        return g.replace(n.copy(id,n.getKind(),n.getX(),n.getY(),p,n.getIns(),n.getWidth(),n.getExtra(),n.getCollapsed(),n.getGroup(),n.getTint()));
    }
    static int node(StudioGraph g,StudioType kind){return g.getNodes().stream().filter(n->n.getKind()==kind).findFirst().orElseThrow().getId();}
    static StudioGraph round(StudioGraph g){return StudioGraph.Companion.read(g.json());}
    public static void main(String[] args)throws Exception{
        String photo="a".repeat(64);
        var base=StudioGraph.Companion.starter();
        for(var t:StudioTemplate.values()){
            var g=t.create(photo);
            if(t==StudioTemplate.PAINT)g=set(g,node(g,StudioType.PAINT),"mask","700,200,300");
            var p=pipeline(g);
            check(p.getFirst().equals(pipeline(round(g)).getFirst()),"template plan "+t);
            check(p==pipeline(g),"immutable pipeline cache");
            check(estimate(p,512,512).getMib()>0,"buffer estimate");
            if(t==StudioTemplate.VARIANTS)check(g.batch().getFirst().size()==4,"template batch");
            if(t==StudioTemplate.EXTEND || t==StudioTemplate.PAINT || t==StudioTemplate.PHOTO || t==StudioTemplate.SHARP)
                check(p.getLoad()!=null && p.getStages().size()==1,"wrong source or stages "+t);
            System.out.println("Passed "+t+" / "+p.getSampler());
        }
        check(base.getIndex().get(5).getVisibleInputs().size()==1 && base.getIndex().get(8).getVisibleInputs().size()==4,"hidden guide ports");
        var ref=StudioTemplate.REFERENCE.create("");
        int id=ref.getNodes().getLast().getId();
        check(pipeline(ref).getGuides().isEmpty(),"empty reference");
        ref=set(ref,id,"photo",photo);
        check(pipeline(round(ref)).getGuides().size()==1,"standalone roundtrip");
        check(pipeline(set(ref,id,"influence","0")).getGuides().isEmpty(),"zero strength");
        check(pipeline(toggleBypass(ref,id)).getGuides().isEmpty(),"bypass");
        check(pipeline(set(ref,id,"auto","off")).getGuides().isEmpty(),"legacy detached");
        var json=new org.json.JSONObject(ref.json());
        var nodes=json.getJSONArray("nodes");
        var widgets=nodes.getJSONObject(nodes.length()-1).getJSONArray("widgets_values");
        widgets.remove(widgets.length()-1);
        check(pipeline(StudioGraph.Companion.read(json.toString())).getGuides().isEmpty(),"older disconnected node");
        var legacy=round(ref.connect(id,8,"reference"));
        check(!legacy.getIndex().get(id).getStandalone() && pipeline(legacy).getGuides().size()==1,"legacy wired");
        check(pipeline(toPhoto(ref).replace(new StudioNode(id+1,StudioType.PHOTO,0,0,Map.of("photo",photo)))).getGuides().isEmpty(),"edit isolation");
        var chained=pipeline(nextSampler(ref));
        check(chained.getGuides().size()==1 && chained.getSampler()==8,"chained root");
        var multi=ref.duplicate(id).duplicate(id);
        check(pipeline(multi).getGuides().size()==3,"3 guides");
        try{pipeline(multi.duplicate(id));throw new AssertionError("4 guides allowed");}catch(IllegalArgumentException ok){}
        var inserted=insertGroup(base,round(extractGroup(base,Set.of(1,4))),"Copy");
        var adapter=inserted.getNodes().getLast();
        check(adapter.getIns().get("model")>16,"internal remap");
        check(visibleNodes(inserted,Set.of("Copy")).size()==base.getNodes().size()+1,"fold");
        check(inserted.compile().equals(base.compile()),"isolated group");
        check(base.arrangeByDepth().equals(base),"pinned nodes");
        var tuning=EngineTuning.Companion;
        check(tuning.cappedThreads(6,8,4096,0)==6,"cool CPU");
        check(tuning.cappedThreads(6,8,4096,3)==2,"thermal CPU cap");
        check(tuning.cappedThreads(6,8,1300,0)==2,"memory CPU cap");
        check(tuning.cappedThreads(1,8,1300,3)==1,"user CPU cap");
        var jobs=variations(base,16,true);
        check(jobs.size()==16 && jobs.getLast().compile().getSeed()==base.compile().getSeed()+15,"variations");
        var edited=withPromptSuffix(base,"sidelight");
        check(edited.compile().getPositive().contains("sidelight") && !base.compile().getPositive().contains("sidelight"), "batch prompt isolation");
        var arranged=base.pin(base.getIndex().keySet(),false).arrangeByDepth();
        for(var a:arranged.getNodes())for(var b:arranged.getNodes()){
            if(a.getId()==b.getId())continue;
            check(a.getX()+a.getWidth()<=b.getX() || b.getX()+b.getWidth()<=a.getX()
                || a.getY()+a.getHeight()<=b.getY() || b.getY()+b.getHeight()<=a.getY(),"arranged overlap");
        }
        var extend=StudioTemplate.EXTEND.create(photo);
        var corner=set(extend,node(extend,StudioType.EXTEND),"side","Top left");
        var est=estimate(pipeline(corner),800,600);
        check(est.getWidth()==928 && est.getHeight()==728,"border geometry");
        var up=StudioTemplate.SHARP.create(photo);
        check(estimate(pipeline(up),800,600).getWidth()==1600,"upscale budget");
        try{estimate(pipeline(up),2048,2048);throw new AssertionError("oversize estimate");}catch(IllegalArgumentException ok){}
        var tmp=Files.createTempDirectory("studio-versions");
        try{
            var store=new StudioVersions(tmp.toFile());
            for(var g:jobs)store.remember("example",g);
            store.remember("example",jobs.getLast());
            var history=store.entries("example");
            check(history.size()==12 && store.entries("other").isEmpty(),"version retention");
            check(StudioGraph.Companion.read(Files.readString(history.getLast().toPath())).compile().equals(jobs.get(4).compile()),"versions order");
        }finally{
            try(var paths=Files.walk(tmp)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}
        }
        System.out.println("Passed references, groups, arrangement, variations, history and cache.");
    }
}

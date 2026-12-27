import com.abrah.nightmare.*;
import static com.abrah.nightmare.StudioPipelineKt.*;
import static com.abrah.nightmare.StudioAdvancedKt.*;
import java.util.*;
import java.nio.file.*;
import org.json.JSONObject;

// Host test. Optional argument writes the example JSON to a staging directory.
class Check080 {
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static StudioGraph set(StudioGraph g,int id,String k,String v){return Check070.set(g,id,k,v);}
    static StudioGraph reload(StudioGraph g){return StudioGraph.Companion.read(g.json());}
    static void reject(Runnable r){try{r.run();throw new AssertionError("Should reject");}catch(IllegalArgumentException expected){}}
    static StudioGraph sheet(StudioGraph g, PromptSheet s){return set(g,5,"builder",s.json());}
    public static void main(String[] args)throws Exception{
        var g=StudioGraph.Companion.starter(new PocketComfy.Plan("",512,512,42));
        g=g.replace(new StudioNode(5,StudioType.ADVANCED,0,0)).connect(2,5,"clip");
        var s=PromptSheet.Companion.read("").add(null)
            .set("s1.style","short curls").set("s1.upper","red jacket")
            .set("s2.style","long braid").set("s2.upper","blue coat")
            .set("scene","Subject 1 hands a cup of coffee to Subject 2.")
            .set("environment","A cozy cafe overlooking a snowy street.")
            .set("light","Warm window light.").set("mood","Candid photograph.");
        g=sheet(g,s);
        g=set(set(set(g,8,"rescale","0.35"),8,"after","randomize"),8,"seed","0");
        g=set(set(g,5,"target1","s2"),5,"target2","s1.upper");
        for(int i=0;i<3;i++)g=g.add(StudioType.REFERENCE,0,0).connect(11+i,5,getReferencePorts().get(i));
        g=g.arrange();
        // Two columns with a clear lane from each image output to its assigned field.
        int[] y={0,1080,0,1640,1240,0,390,1470,930,1580,1750,162,464,766};
        for(int i=1;i<=10;i++){
            var n=g.getIndex().get(i);
            int x=Set.of(5,6,8,9,10).contains(i)?410:0;
            g=g.replace(n.copy(i,n.getKind(),x,y[i],n.getParams(),n.getIns(),x==410?318:280,0,false,"",0));
        }
        for(int i=11;i<=13;i++){
            var n=g.getIndex().get(i);
            g=g.replace(n.copy(i,n.getKind(),0,y[i],n.getParams(),n.getIns(),280,0,false,"",0));
        }
        g=g.pin(g.getIndex().keySet(),true);
        var example=new JSONObject(g.json()).toString(2);
        g=StudioGraph.Companion.read(example);
        check(g.getNodes().stream().allMatch(StudioNode::getPinned),"lost workflow pins");
        check(g.arrange().equals(g),"pinned arrangement");
        var unpin=reload(g.pin(Set.of(5),false));
        check(!unpin.getIndex().get(5).getPinned() && unpin.getIndex().get(6).getPinned(),"unlock one");
        check(!g.duplicate(5).getIndex().get(14).getPinned(),"unlocked duplicate");
        check(g.getIndex().get(5).at(600f,400f).equals(g.getIndex().get(5)),"pinned move");
        check(!unpin.getIndex().get(5).at(600f,400f).equals(g.getIndex().get(5)),"move unlocked");
        check(reload(g.pin(g.getIndex().keySet(),false)).getNodes().stream().noneMatch(StudioNode::getPinned),"unlock all");
        var basic=pipeline(g);
        check(basic.getGuides().isEmpty() && basic.getFirst().getPositive().contains("Subject 1 hands") && !basic.getFirst().getPositive().contains("image 1"),"blank refs");
        check(g.batch().getFirst().get(0).compile().getSeed()>0 && basic.getFirst().getSpeed()==1.0 && basic.getFirst().getSteps()==4,"startup");
        var expanded=reload(sheet(g,s.set("expand","1"))).compile().getPositive();
        check(expanded.contains("Subject 1 [")&&expanded.contains("Subject 2 [")&&expanded.contains("blue coat"),"expansion");
        var dup=s.add(1);
        check(dup.get("s3.upper").equals("red jacket"),"duplicate copies subject fields");
        var fresh=dup.remove(3).add(null);
        check(fresh.getIds().equals(List.of(1,2,3)) && fresh.subject(3).isEmpty(),"reuse last number with empty fields");
        var gap=dup.remove(2).add(null);
        check(gap.getIds().equals(List.of(1,3,4)) && gap.get("s3.upper").equals("red jacket"),"middle deletion preserves higher IDs");
        var legacy=PromptSheet.Companion.read("{\"ids\":\"1\",\"next\":\"3\"}");
        check(legacy.add(null).getIds().equals(List.of(1,2)), "ignore old next counter");
        check(legacy.set("next","10000").add(null).getIds().equals(List.of(1,2)), "stale counter cannot block add");
        check(dup.remove(3).remove(2).add(1).get("s2.upper").equals("red jacket"),"duplicate follows highest remaining ID");
        var full=s;
        for(int i=3;i<=16;i++)full=full.add(null);
        check(!full.getCanAdd() && full.remove(16).add(null).getIds().equals(full.getIds()),"subject limit and reuse");
        reject(()->s.remove(1).compile(List.of()));
        check(!s.set("off:s1.hair","1").compile(List.of()).contains("short curls"),"disabled hair");
        check(s.set("w:s1.upper","1.4").compile(List.of()).contains("(red jacket:1.4)"),"weight");
        for(int i=0;i<3;i++){
            g=reload(set(g,11+i,"photo",String.valueOf(i).repeat(64)));
            check(pipeline(g).getGuides().size()==i+1,"guide count");
        }
        var three=g;
        check(set(g,11,"preserveRef","on").compile().getPositive().contains("Preserve the requested details of image 1"),"preserve");
        check(g.compile().getPositive().contains("image 3 for Subject 1 · Upper body"),"target");
        check(!set(g,11,"influence","0").compile().getPositive().contains("image 3"),"renumbering");
        check(pipeline(sheet(g,s.set("off:s1.clothes","1"))).getGuides().size()==2,"inactive reference");
        check(pipeline(reload(g.addSubtraction())).getGuides().size()==3,"subtract");
        check(pipeline(reload(nextSampler(g))).getGuides().size()==3,"latent pass");
        check(pipeline(reload(set(StudioRegionsKt.appendRegion(g),14,"phrase","a subject"))).getGuides().size()==3,"regions");
        reject(()->three.connect(11,8,"reference").compile());
        var masked=reload(set(set(g,11,"crop","10,20,90,80"),11,"isolate","O700,300,400,9000,9900"));
        check(pipeline(masked).getGuides().get(0).value("isolate").startsWith("O700"),"mask");
        reject(()->cropBounds("10,0,10,100"));
        var trailing=g.add(StudioType.SUBJECT,0,0).connect(5,14,"positive").connect(14,8,"positive");
        check(set(trailing,14,"phrase","extra").compile().getPositive().endsWith("extra"),"prompt fragments");
        check(pipeline(g.add(StudioType.ROUTE_IMAGE,0,0).connect(11,14,"in").connect(14,5,"reference")).getGuides().size()==3,"route");
        if(args.length>0)Files.writeString(Path.of(args[0]),example);
        System.out.println("080 passed. Layout locks, Structured subjects, expansion, deletion, weights, 0-3 guides, overflow, bypass, masks, reroutes, regions, subtraction, chained samplers, fragments, workflow and batch.");
    }
}

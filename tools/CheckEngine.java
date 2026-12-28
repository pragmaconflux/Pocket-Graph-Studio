import com.abrah.nightmare.*;
import java.nio.file.*;
import static com.abrah.nightmare.StudioPipelineKt.*;
import static com.abrah.nightmare.StudioProjectsKt.*;

class CheckEngine {
    static void check(boolean ok,String message) {
        if(!ok)throw new AssertionError(message);
    }
    public static void main(String[] args)throws Exception {
        var template=StudioGraph.Companion.read(Files.readString(Path.of(args[0])));
        int latent=CheckRoadmap.node(template,StudioType.LATENT);
        for(int size:new int[]{1024,1152,1280,1408,1536,1792,2048}){
            var graph=CheckRoadmap.set(CheckRoadmap.set(template,latent,"width",""+size),latent,"height",""+size);
            var pipe=pipeline(graph.batch().getFirst().getFirst());
            try{
                var result=estimate(pipe,pipe.getFirst().getWidth(),pipe.getFirst().getHeight());
                check(size==1024 && result.getWidth()==3072,"oversize job accepted");
            }catch(IllegalArgumentException e){
                check(size>1024 && e.getMessage().contains("#15") && e.getMessage().contains(""+(size*3)),e.toString());
            }
            if(size==1152){
                var bypass=toggleBypass(graph,CheckRoadmap.node(graph,StudioType.UPSCALE));
                check(estimate(pipeline(bypass),size,size).getWidth()==1728,"bypassed upscale");
            }
        }
        var larger=CheckRoadmap.set(CheckRoadmap.set(template,latent,"width","1152"),latent,"height","1152");
        var mixed=java.util.List.of(template,larger);
        try{
            preflight(mixed,null,p->new kotlin.Pair<>(p.getFirst().getWidth(),p.getFirst().getHeight()));
            throw new AssertionError("partly invalid batch accepted");
        }catch(IllegalArgumentException bad){
            check(bad.getMessage().contains("Job 2") && bad.getMessage().contains("3456"),"wrong failing job");
        }
        var photo=StudioTemplate.SHARP.create("b".repeat(64));
        check(preflight(java.util.List.of(photo),photo,p->{throw new AssertionError("resume accessed photo");}).getFirst()==null,"recovery");
        var up=pipeline(StudioTemplate.SHARP.create("a".repeat(64)));
        check(!getNeedsDiffusion(up) && getNeedsDiffusion(pipeline(StudioTemplate.EXTEND.create("a".repeat(64)))) &&
            getNeedsDiffusion(pipeline(template)),"image-only setup gate");
        check(estimate(up,2048,1024).getWidth()==4096,"legal rectangular output");
        try{estimate(up,2048,2048);throw new AssertionError("oversize photo");}
        catch(IllegalArgumentException e){check(e.getMessage().contains("4096"),e.toString());}
        var plain=StudioTemplate.NORMAL.create("");
        var sampler=plain.samplerNode();
        for(String port:java.util.List.of("positive","negative")){
            var node=plain.getIndex().get(sampler.getIns().get(port));
            check(node.getKind()==StudioType.TEXT && node.getIns().containsKey("clip"),"normal "+port);
            plain=CheckRoadmap.set(plain,node.getId(),"text","my "+port);
        }
        var plan=pipeline(CheckRoadmap.round(plain)).getFirst();
        check(plan.getPositive().equals("my positive") && plan.getNegative().equals("my negative"),"plain round trip");
        var added=connectPromptEncoder(plain.add(StudioType.TEXT,0f,0f));
        check(added.getNodes().getLast().getIns().containsKey("clip") && added.samplerNode().equals(plain.samplerNode()),"new prompt connection");
        check(StudioWorkspaceKt.nodeCategories("normal prompt").get("Prompts").contains(StudioType.TEXT),"normal prompt search");
        var meter=StudioMetrics.Companion;
        check(meter.wantsJpeg(false,false,false,true,false),"non-Studio preview");
        check(!meter.wantsJpeg(true,false,false,true,false) && !meter.wantsJpeg(true,true,true,true,false),"no duplicate stream");
        check(meter.wantsJpeg(true,true,false,true,false) && !meter.wantsJpeg(true,true,false,true,true),"monitor and filter");
        var heat=EngineTuning.Companion;
        check(!heat.needsCooling(2,false,0) && heat.needsCooling(3,false,0),"cooling entry");
        check(heat.needsCooling(3,true,100000) && heat.needsCooling(2,true,59000),"severe and hysteresis");
        check(!heat.needsCooling(1,true,0) && !heat.needsCooling(2,true,60000),"safe resume");
        var series=StudioPerformanceKt.probeSeries(100,1024);
        var a=pipeline(series.get(0));var b=pipeline(series.get(1));var c=pipeline(series.get(2));
        check(a.getFirst().getParts().isEmpty() && a.getFirst().getAdapters().isEmpty() && a.getStages().isEmpty()
            && a.getFirst().getSteps()==4 && a.getFirst().getSpeed()!=0.0,"benchmark uses stock four-step path");
        check(!a.getSave() && a.getFirst().getWidth()==1024 && a.getFirst().getPositive().equals(b.getFirst().getPositive())
            && !b.getFirst().getPositive().equals(c.getFirst().getPositive()) && b.getFirst().getSeed()==c.getFirst().getSeed(),"probe series");
        var migrated=StudioMetrics.Companion.migrateCsv(java.util.List.of("a,heap","1,23"),"a,paint_s,extend_s,heap");
        check(migrated.getFirst().equals("1,,,23"),"CSV migration");
        System.out.println("Passed size preflight, exact cap, bypass and photo dimensions");
    }
}

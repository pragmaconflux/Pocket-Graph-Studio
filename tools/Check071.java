import java.nio.file.*;
import java.util.*;
import com.abrah.nightmare.*;
import static com.abrah.nightmare.StudioPipelineKt.*;

class Check071 {
    static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    static StudioGraph set(StudioGraph g,int id,String k,String v){return Check070.set(g,id,k,v);}
    static int seed(StudioGraph g,int id){return Integer.parseInt(g.getIndex().get(id).value("seed"));}
    static StudioGraph reload(StudioGraph g){return StudioGraph.Companion.read(g.json());}
    public static void main(String[] args)throws Exception {
        var base=StudioGraph.Companion.starter(new PocketComfy.Plan("A red sailboat",512,512,42));
        var chain=nextSampler(base);
        for(var mode:List.of("fixed","increment","decrement","randomize")){
            var g=set(chain,11,"after",mode);
            for(int i=0;i<4;i++){
                var pair=g.batch();
                var job=reload(pair.getFirst().get(0));
                var next=reload(pair.getSecond());
                check(job.compile().getSeed()==42 && seed(next,8)==42,"primary changed");
                check(pipeline(job).getContinuations().get(0).getFirst()==seed(g,11),"pass seed not used");
                check(job.getIndex().get(11).value("after").equals("fixed"),"snapshot mode");
                check(next.getIndex().get(11).value("after").equals(mode),"mode lost");
                int s=seed(g,11),n=seed(next,11);
                check(switch(mode){case "increment"->n==s+1;case "decrement"->n==s-1;case "fixed"->n==s;default->n!=s && n>0;},mode);
                g=next;
            }
        }
        var many=set(set(set(chain,8,"batch","3"),8,"after","increment"),11,"after","decrement").batch();
        check(seed(many.getSecond(),8)==45 && seed(many.getSecond(),11)==39,"next batch");
        for(int i=0;i<3;i++){
            var job=many.getFirst().get(i);
            check(seed(job,8)==42+i && seed(job,11)==42-i,"batch seed");
        }
        var zero=set(set(base,8,"seed","0"),8,"after","randomize").batch();
        check(seed(zero.getFirst().get(0),8)>0 && seed(zero.getSecond(),8)>0,"unresolved zero");
        var wrap=set(set(chain,11,"seed","2147483647"),11,"after","increment").batch();
        check(seed(wrap.getSecond(),11)==1,"wrap high");
        var low=set(set(chain,11,"seed","1"),11,"after","decrement").batch();
        check(seed(low.getSecond(),11)==Integer.MAX_VALUE,"wrap low");
        var unused=set(base.duplicate(8),11,"after","increment");
        check(seed(unused.batch().getSecond(),11)==42,"unconnected sampler changed");
        var shared=insertImage(set(base,8,"after","increment"),StudioType.REFINE);
        check(seed(shared.batch().getSecond(),8)==43,"shared seed advanced twice");
        var edit=insertImage(base.duplicate(8),StudioType.REFINE).connect(11,12,"settings");
        check(seed(set(edit,11,"after","increment").batch().getSecond(),11)==43,"refinement");
        for(String path:args) {
            var g=StudioGraph.Companion.read(Files.readString(Path.of(path)));
            check(seed(g,8)==42 && seed(g.batch().getSecond(),8)==42,"fixed import");
            check(g.getIndex().get(11).value("keepOriginal").equals("on"),"original changed");
            g=set(set(g,8,"seed","0"),8,"after","randomize");
            var jobs=set(g,8,"batch","2").batch().getFirst();
            int a=jobs.get(0).compile().getSeed(), b=jobs.get(1).compile().getSeed();
            check(a>0 && a!=b,"repeat in batch");
            check(!key(a).equals(key(b)) && key(a).equals(key(a)),"cache keys");
        }
        System.out.println("071 seed checks passed for chained, shared, detached and single samplers, batches, randomize, wrap, reload and generator keys");
    }
    static String key(int seed){return GraphKt.cacheKey("moss.sample","test",Map.of("seed",""+seed),Map.of());}
}

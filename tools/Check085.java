import com.abrah.nightmare.*;
import androidx.compose.ui.graphics.vector.PathParser;
import java.nio.file.*;
import java.util.*;
import static com.abrah.nightmare.NodeAction.*;
import static com.abrah.nightmare.StudioExtrasKt.nodeActions;
import static com.abrah.nightmare.StudioPipelineKt.toggleBypass;

class Check085 {
    static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}
    public static void main(String[] args)throws Exception{
        var g=StudioGraph.Companion.read(Files.readString(Path.of(args[0])));
        var n=g.getIndex().get(6);
        check(nodeActions(g,n).equals(List.of(UNLOCK,COLLAPSE,COPY,DUPLICATE,BYPASS,DELETE)),"locked text node");
        var unlocked=g.pin(Set.of(6),false);
        var free=unlocked.getIndex().get(6);
        check(nodeActions(unlocked,free).containsAll(List.of(LOCK,RESET)),"resized");
        var normal=free.copy(6,free.getKind(),0,0,free.getParams(),free.getIns(),260,0,true,"",0);
        check(!nodeActions(unlocked,normal).contains(RESET)&&nodeActions(unlocked,normal).contains(EXPAND),"default and folded");
        for(var x:g.getNodes()){
            var menu=nodeActions(g,x);
            check(menu.getLast()==DELETE && !menu.contains(RESET) && new HashSet<>(menu).size()==menu.size(),"locked menu");
            if(menu.contains(BYPASS)){
                var off=toggleBypass(g,x.getId());
                check(nodeActions(off,off.getIndex().get(x.getId())).contains(ENABLE),"enable");
            }
        }
        check(!nodeActions(g,g.getIndex().get(8)).contains(BYPASS),"required sampler");
        for(var a:NodeAction.values()){
            check(new PathParser().parsePathString(a.getPathData()).toNodes().size()>=3,"icon "+a);
        }
        System.out.println("085 passed. Locked, resized, folded, bypassed and required nodes, all example menus and Compose icon paths.");
    }
}
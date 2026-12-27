import com.abrah.nightmare.*;
import org.json.JSONObject;
import java.nio.file.*;
import java.util.*;
import static com.abrah.nightmare.StudioSnapKt.*;
import static com.abrah.nightmare.StudioAdvancedKt.*;

class Check081 {
    static void check(boolean ok, String msg){ if(!ok)throw new AssertionError(msg); }
    static StudioNode card(int id, float x, float y, boolean pin, String group){
        return new StudioNode(id,StudioType.TEXT,x,y,Map.of("text","test"),Map.of(),260,0,false,group,0,pin);
    }
    static void xy(StudioNode n, float x, float y){
        check(n.getX()==x && n.getY()==y,"expected "+x+","+y+" found "+n.getX()+","+n.getY());
    }
    static void testSubjects(StudioGraph graph){
        var original=graph.getIndex().get(5);
        var deleteTwo=planSubjectRemoval(graph,original,2);
        var afterDelete=Check080.reload(graph.replace(deleteTwo.getDraft()));
        var replacement=afterDelete.getIndex().get(5).getSheet().add(null);
        check(replacement.getIds().equals(List.of(1,2)) && replacement.subject(2).isEmpty(),"replace subject 2 after reopening");
        var edited=Check080.reload(Check080.sheet(afterDelete,replacement));
        check(edited.getIndex().get(5).getIns().equals(Map.of("clip",2,"reference",11,"reference_3",13)) &&
            edited.getIndex().get(5).getSheet().subject(1).equals(original.getSheet().subject(1)),"preserve unrelated references and fields");
        var plan=planSubjectRemoval(graph,original,1);
        var draft=plan.getDraft();
        check(plan.getMentions() && plan.getDisconnected().equals(Set.of(11,13)) && plan.getOptional().equals(Set.of(11,13)),"direct and clothing links");
        check(draft.getIns().equals(Map.of("clip",2,"reference_2",12)),"keep unaffected inputs");
        check(original.getIns().size()==4 && original.getSheet().getIds().size()==2,"cancel changes");
        var s=draft.getSheet();
        check(s.getIds().equals(List.of(2)) && s.get("s1.upper").isEmpty() && s.get("s2.upper").equals("blue coat"),"retain stable IDs");
        var fixed=clearMissingMentions(s);
        check(fixed.compile(List.of()).contains("Subject 2") && !fixed.get("scene").contains("Subject 1"),"scene cleanup");
        var detached=graph.replace(draft);
        check(dropUnusedReferences(detached,Set.of()).equals(detached),"keep cards by default");
        var pruned=dropUnusedReferences(detached,Set.of(11,12,5));
        check(pruned.getNodes().size()==graph.getNodes().size()-1 && !pruned.getIndex().containsKey(11) && pruned.getIndex().containsKey(13),"individual optional removal");
        var one=Check080.sheet(pruned,fixed);
        check(Check080.reload(one).compile().getPositive().contains("blue coat"),"after delete");
        var last=planSubjectRemoval(one,one.getIndex().get(5),2);
        var zero=clearMissingMentions(last.getDraft().getSheet()).set("scene","A cozy cafe.");
        var empty=Check080.reload(Check080.sheet(dropUnusedReferences(one.replace(last.getDraft()),Set.of(12)),zero));
        check(empty.getIndex().get(5).getSheet().getIds().isEmpty() && empty.compile().getPositive().contains("A cozy cafe."),"scene only");
        check(empty.getIndex().get(5).getSheet().add(null).getIds().equals(List.of(1)),"restart at 1 after last deletion");
        var shared=graph.add(StudioType.ROUTE_IMAGE,0,0);
        var route=shared.getNodes().getLast();
        shared=shared.connect(11,route.getId(),route.getKind().getInputs().get(0).getFirst());
        check(planSubjectRemoval(shared,original,1).getOptional().equals(Set.of(13)),"shared reference");
        check(dropUnusedReferences(shared.replace(draft),Set.of(11)).getIndex().containsKey(11),"recheck shared card");
        var reused=graph.connect(11,5,"reference_2");
        check(!planSubjectRemoval(reused,reused.getIndex().get(5),1).getOptional().contains(11),"same node reused on another subject");
        var many=PromptSheet.Companion.read("");
        for(int i=2;i<=10;i++)many=many.add(null);
        many=many.set("scene","Subject 1 and Subject 10").set("s10.color","silver");
        var ten=clearMissingMentions(many.remove(1));
        check(ten.get("s10.color").equals("silver") && ten.get("scene").contains("Subject 10"),"whole numbers");
        System.out.println("Subject removal passed. Shared references, optional pruning, cancel, mentions, scene only and stable IDs.");
    }
    public static void main(String[] args)throws Exception {
        var a=card(1,3,-7,false,"G");
        var b=card(2,45,17,false,"G");
        var locked=card(3,151,152,true,"G");
        var other=card(4,133,97,false,"");
        var graph=new StudioGraph(List.of(a,b,locked,other));
        var move=new StudioMove(graph,a,Set.of());
        for(float zoom:new float[]{0.25f,0.5f,1f,2f,4f}){
            var target=move.drag(18*zoom/zoom,-25*zoom/zoom,true);
            xy(target,28,-28);
            xy(move.apply(b,target),70,-4);
            check(move.apply(locked,target)==locked && move.apply(other,target)==other,"locked or unrelated node moved");
        }
        xy(move.drag(18,-25,false),21,-32);
        xy(move.nudge(1,0,true),28,-7);
        xy(move.nudge(0,-1,true),3,-28);
        xy(move.nudge(1,0,false),13,-7);
        var selection=new StudioMove(graph,a,Set.of(1,3,4));
        var target=selection.drag(-35,27,true);
        xy(target,-28,28);
        xy(selection.apply(other,target),102,132);
        check(selection.apply(b,target)==b && selection.apply(locked,target)==locked,"selection");
        var pin=new StudioMove(graph,locked,Set.of(1,3));
        check(pin.drag(50,50,true)==locked && pin.apply(a,locked)==a,"pinned anchor");
        for(int sign:new int[]{-1,1}){
            var edge=move.drag(sign*100000f,sign*100000f,true);
            var sibling=move.apply(b,edge);
            check(Math.abs(sibling.getX())<=50000 && Math.abs(sibling.getY())<=50000,"bounds");
            check(sibling.getX()-edge.getX()==42 && sibling.getY()-edge.getY()==24,"spacing");
            check(edge.getX()%NODE_GRID==0 && edge.getY()%NODE_GRID==0,"off grid at edge");
        }
        var orig=StudioGraph.Companion.read(Files.readString(Path.of(args[0])));
        var list=new ArrayList<StudioNode>();
        for(var n:orig.getNodes().stream().sorted(Comparator.comparingDouble(StudioNode::getY)).toList()){
            float x=snapCoordinate(n.getX()), y=snapCoordinate(n.getY());
            for(var prev:list)if(x<prev.getX()+prev.getWidth() && x+n.getWidth()>prev.getX())
                y=Math.max(y,(float)Math.ceil((prev.getY()+prev.getHeight()+18)/NODE_GRID)*NODE_GRID);
            list.add(n.copy(n.getId(),n.getKind(),x,y,n.getParams(),n.getIns(),n.getWidth(),n.getExtra(),n.getCollapsed(),n.getGroup(),n.getTint(),n.getPinned()));
        }
        list.sort(Comparator.comparingInt(n->orig.getNodes().indexOf(orig.getIndex().get(n.getId()))));
        var example=new StudioGraph(list);
        var json=new JSONObject(example.json()).toString(2);
        var round=StudioGraph.Companion.read(json);
        check(round.compile().equals(orig.compile()),"sample generation settings");
        for(var n:round.getNodes()){
            check(n.getPinned() && n.getX()%NODE_GRID==0 && n.getY()%NODE_GRID==0,"sample lock and alignment");
            for(var m:round.getNodes())if(n.getId()!=m.getId())
                check(n.getX()+n.getWidth()<=m.getX() || m.getX()+m.getWidth()<=n.getX() ||
                      n.getY()+n.getHeight()<=m.getY() || m.getY()+m.getHeight()<=n.getY(),"overlap "+n.getId()+"/"+m.getId());
        }
        testSubjects(round);
        Files.writeString(Path.of(args[1]),json);
        System.out.println("081 passed. Zoom, negative coordinates, group offsets, box selection, locks, free movement, keyboard, bounds and aligned example.");
    }
}

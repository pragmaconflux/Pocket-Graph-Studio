import com.abrah.nightmare.*;
import static com.abrah.nightmare.StudioDetailKt.*;
import static com.abrah.nightmare.StudioPickKt.*;
import static com.abrah.nightmare.StudioPipelineKt.*;
import java.nio.file.*;
import java.util.*;

/** Run with the Advanced Prompt JSON. Covers choosing detail areas and assigning subjects. */
class Check087 {
    static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}
    static DetailArea area(String kind,float x,float y,float side,float score){return new DetailArea(kind,x,y,side,side,score);}
    static StudioNode detail(StudioGraph g){
        return g.getNodes().stream().filter(n->n.getKind()==StudioType.DETAIL).findFirst().orElseThrow();
    }
    public static void main(String[] args)throws Exception{
        var left=area("Face",200,200,160,.7f);
        var right=area("Face",700,200,200,.9f);
        var hand=area("Hand",230,240,60,.6f);
        var foot=area("Feet",500,900,120,.5f);
        var all=List.of(foot,hand,right,left);

        var picks=detailPicks(all,"Largest",null);
        check(picks.stream().map(DetailPick::getArea).toList().equals(List.of(left,right,hand,foot)),"reading order");
        check(picks.stream().filter(DetailPick::getOn).map(DetailPick::getArea).toList().equals(List.of(right)),"target preselects");
        check(detailPicks(all,"All",null).stream().allMatch(DetailPick::getOn),"all preselected");
        check(detailPicks(List.of(),"All",null).isEmpty(),"nothing found");

        // A hand in front of a face must stay reachable, and empty space must do nothing.
        check(picks.get(pickAt(picks,235,245,0)).getArea()==hand,"smallest box wins");
        check(picks.get(pickAt(picks,150,150,0)).getArea()==left,"face under finger");
        check(pickAt(picks,1000,1000,0)==-1,"empty space");
        check(pickAt(picks,565,900,0)==-1 && picks.get(pickAt(picks,565,900,10)).getArea()==foot,"touch margin");

        // The cap never drops an area that the Target setting chose.
        var crowd=new ArrayList<DetailArea>();
        for(int i=0;i<20;i++)crowd.add(area("Hand",40*i+20,50,20,.9f));
        var big=area("Face",400,500,300,.1f);
        crowd.add(big);
        var capped=detailPicks(crowd,"Largest",null);
        check(capped.size()==PICK_LIMIT && capped.getFirst().getArea()==big && capped.getFirst().getOn(),"cap keeps target");

        var orig=Check084.read(args[0]);
        var g=orig.getIndex().containsKey(16)?orig:Check084.sample(orig);
        int id=detail(g).getId();
        check(detail(g).value("pick").equals("off"),"off by default");
        var on=Check080.reload(Check080.set(g,id,"pick","on"));
        check(detail(on).value("pick").equals("on") && on.compile().equals(g.compile()),"saved, same base image");
        Check080.reject(()->pipeline(Check080.set(g,id,"pick","maybe")));

        // Workflows saved before 0.8.7 have one value fewer on this node.
        var json=new org.json.JSONObject(g.json());
        var nodes=json.getJSONArray("nodes");
        for(int i=0;i<nodes.length();i++){
            var n=nodes.getJSONObject(i);
            if(n.getInt("id")!=id)continue;
            var values=n.getJSONArray("widgets_values");
            check("off".equals(values.getString(values.length()-1)),"new value is last");
            values.remove(values.length()-1);
        }
        var older=StudioGraph.Companion.read(json.toString());
        check(detail(older).value("pick").equals("off") && detail(older).value("feet").equals(detail(g).value("feet")),"older workflow");

        // Two people: automatic text stays neutral, an assigned area uses only its own subject.
        var s=pipeline(g).getStages().getFirst().getDetailSheet().set("s1.face","hazel eyes").set("s2.face","green eyes");
        check(detailSubjects(s).equals(List.of(1,2)),"active subjects");
        check(detailPicks(all,"All",s).stream().allMatch(p->p.getSubject()==0),"never guess a person");
        var neutral=detailText(s,"Face",42,0);
        check(!neutral.contains("hazel") && !neutral.contains("green"),"neutral");
        check(neutral.equals(detailText(null,"Face",42)),"neutral equals no sheet");
        var second=detailText(s,"Face",42,2);
        check(second.contains("green eyes") && !second.contains("hazel"),"assigned subject");
        var solo=s.set("off:s2","1");
        check(!detailText(solo,"Face",42,2).contains("green"),"subject turned off");
        check(detailPicks(List.of(left,hand),"All",solo).stream().allMatch(p->p.getSubject()==1),"one person, one subject");
        check(detailPicks(all,"All",solo).stream().allMatch(p->p.getSubject()==0),"two faces, one subject");
        System.out.println("087 passed. Detail areas: order, target, cap, touch, subjects, saved setting, older workflows and validation.");
    }
}

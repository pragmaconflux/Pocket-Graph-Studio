import com.abrah.nightmare.*;
import static com.abrah.nightmare.StudioPipelineKt.*;
import static com.abrah.nightmare.StudioDetailKt.*;
import java.nio.file.*;
import java.util.*;

class Check084 {
    static void check(boolean test,String msg){if(!test)throw new AssertionError(msg);}
    static StudioGraph read(String name)throws Exception{return StudioGraph.Companion.read(Files.readString(Path.of(name)));}
    static StudioGraph sample(StudioGraph g){
        var upgraded=withDetailer(g);
        var cards=new ArrayList<StudioNode>();
        for(var n:upgraded.getNodes()){
            int id=n.getId();
            float y=switch(id){case 16->1988;case 15->2436;case 14->2464;case 10->2772;default->n.getY();};
            cards.add(n.copy(id,n.getKind(),id==16?448:n.getX(),y,n.getParams(),n.getIns(),id==16?336:n.getWidth(),n.getExtra(),false,n.getGroup(),n.getTint(),true));
        }
        return new StudioGraph(cards);
    }
    static void geometry(){
        var p=new ArrayList<>(Collections.nCopies(17,new DetailPoint(0,0,0)));
        check(footAreas(p,896,1408,.3f).isEmpty(),"no person");
        p.set(11,new DetailPoint(470,645,.75f));p.set(13,new DetailPoint(463,1005,.70f));p.set(15,new DetailPoint(662,1102,.86f));
        p.set(12,new DetailPoint(360,620,.79f));p.set(14,new DetailPoint(402,987,.59f));p.set(16,new DetailPoint(451,1248,.82f));
        var targets=footAreas(p,896,1408,.30f);
        check(targets.size()==2 && footAreas(p,896,1408,.95f).isEmpty(),"two feet and confidence");
        p.set(15,new DetailPoint(451,1248,.88f));
        check(footAreas(p,896,1408,.30f).size()==1,"overlapping feet");
        p.set(14,new DetailPoint(0,0,.11f));p.set(15,new DetailPoint(451,1428,.88f));
        check(footAreas(p,896,1408,.30f).isEmpty(),"out of frame and missing knee");
        var face=new DetailArea("Face",32,47,60,82,.9f);
        for(var a:List.of(face,targets.get(0),targets.get(1))){
            var c=detailCrop(a,896,1408,.12f);
            check(c.getLeft()>=0&&c.getTop()>=0&&c.getLeft()+c.getSide()<=896&&c.getTop()+c.getSide()<=1408,"crop");
            int[] mask=detailMask(a,c,.12f,6,List.of(face));
            check(Arrays.stream(mask).anyMatch(x->x==-1)&&Arrays.stream(mask).anyMatch(x->(x&255)==0)&&Arrays.stream(mask).anyMatch(x->(x&255)>0&&(x&255)<255),"feather");
        }
        var hand=new DetailArea("Hand",32,47,25,32,.5f);
        check(Arrays.stream(detailMask(hand,detailCrop(hand,512,512,.1f),.1f,6,List.of(face))).allMatch(x->(x&255)==0),"cheek protected");
        check(selectDetails(List.of(hand,face),"Largest").getFirst()==face,"largest");
        check(selectDetails(Collections.nCopies(8,face),"All").size()==6,"limit");
    }
    public static void main(String[] args)throws Exception{
        var orig=read(args[0]);
        var g=orig.getIndex().containsKey(16)?orig:sample(orig);
        var loaded=Check080.reload(g);
        var chain=pipeline(loaded);
        check(chain.getStages().size()==2 && chain.getSave(),"stages");
        var detail=chain.getStages().getFirst();
        var n=detail.getNode();
        check(n.getKind()==StudioType.DETAIL && n.getIns().equals(Map.of("image",9,"settings",8)),"detailer connections");
        check(chain.getStages().getLast().getNode().getKind()==StudioType.UPSCALE && loaded.getIndex().get(15).getIns().equals(Map.of("upscale_model",14,"image",16)),"upscale connections");
        check(loaded.getIndex().get(10).getIns().get("images")==15 && loaded.compile().equals(orig.compile()),"base generation");
        check(detail.getSettings().getSeed()==chain.getFirst().getSeed() && detail.getDetailSheet().equals(loaded.getIndex().get(5).getSheet()),"settings and subject");
        check(detailStrength(n,"Face")==.3 && detailStrength(n,"Hand")==.25 && detailStrength(n,"Feet")==.25,"independent strength");
        check(detailStrength(Check080.set(g,16,"hands","0").getIndex().get(16),"Hand")==0,"skip hands");
        var legacy=Check080.set(g,16,"detect","Both").getIndex().get(16);
        check(detailStrength(legacy,"Hand")==.3 && detailStrength(legacy,"Feet")==0,"legacy mode");
        var off=Check080.reload(toggleBypass(g,16));
        check(pipeline(off).getStages().size()==1 && pipeline(toggleBypass(off,15)).getStages().isEmpty(),"bypass");
        check(pipeline(toggleBypass(off,16)).equals(chain),"restore");
        var s=detail.getDetailSheet().set("s1.face","hazel eyes").set("s1.hands","gold ring").set("s1.feet","red shoes").set("w:s1.hands","1.2");
        check(!detailText(s,"Face",42).contains("hazel eyes"),"ambiguous subjects");
        s=s.set("off:s2","1").set("scene","Subject 1 waves.");
        var ss=pipeline(Check080.reload(Check080.sheet(g,s))).getStages().getFirst().getDetailSheet();
        check(detailText(ss,"Face",42).contains("hazel eyes")&&!detailText(ss,"Face",42).contains("shoes"),"isolated face");
        check(detailText(ss,"Hand",42).contains("(gold ring:1.2)") && !detailText(ss,"Hand",42).contains("hazel"),"hands");
        check(detailText(ss,"Feet",42).contains("red shoes")&&!detailText(ss.set("off:s1.feet","1"),"Feet",42).contains("red shoes"),"feet");
        check(pipeline(g.batch().getFirst().getFirst()).getStages().size()==2,"batch");
        Check080.reject(()->withDetailer(g));
        Check080.reject(()->pipeline(Check080.set(g,16,"feet","1.1")));
        Check080.reject(()->pipeline(Check080.set(g,16,"detect","unknown")));
        geometry();
        if(args.length>1)Files.writeString(Path.of(args[1]),new org.json.JSONObject(loaded.json()).toString(2));
        System.out.println("084 passed. Connected detail, modes, masks, crop bounds, ankle estimates, bypass, settings, scoped prompts, batch and reload.");
    }
}
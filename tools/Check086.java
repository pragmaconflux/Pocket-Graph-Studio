import com.abrah.nightmare.*;
import java.nio.file.*;
import java.util.*;

/** Run with the Advanced Prompt JSON. Covers snapping a resized node to the sizes of other nodes. */
class Check086 {
    static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}
    static boolean near(float a,float b){return Math.abs(a-b)<.01f;}
    static StudioNode card(int id,StudioType kind,float width,float extra,boolean folded,boolean pin){
        return new StudioNode(id,kind,id*800f,0,kind.getDefaults(),Map.of(),width,extra,folded,"",0,pin);
    }
    public static void main(String[] args)throws Exception{
        var a=card(1,StudioType.TEXT,300,50,false,false);          // 300 x 222
        var b=card(2,StudioType.TEXT,400,150,false,true);          // 400 x 322, locked
        var folded=card(3,StudioType.TEXT,520,0,true,false);       // width only
        var sampler=card(4,StudioType.SAMPLE,640,0,false,false);   // taller natural height
        var g=new StudioGraph(List.of(a,b,folded,sampler));
        var size=new StudioResize(g,a);

        var both=size.drag(95,105,12);
        check(near(both.getNode().getWidth(),400) && near(both.getNode().getHeight(),b.getHeight()),"match both");
        check(both.getWidths().equals(Set.of(2)) && both.getHeights().equals(Set.of(2)),"highlight, locked target");
        check(both.getNode().getX()==a.getX() && both.getNode().getY()==a.getY(),"position moved");
        var one=size.drag(95,60,12);
        check(near(one.getNode().getWidth(),400) && near(one.getNode().getExtra(),110) && one.getHeights().isEmpty(),"independent axes");
        var away=size.drag(80,80,12);
        check(near(away.getNode().getWidth(),380) && near(away.getNode().getExtra(),130) && away.getWidths().isEmpty(),"pull free");
        var off=size.drag(95,95,0);
        check(near(off.getNode().getWidth(),395) && near(off.getNode().getExtra(),145) && off.getWidths().isEmpty() && off.getHeights().isEmpty(),"switch off");

        // The canvas divides both finger travel and the 12 dp reach by zoom.
        for(float zoom:new float[]{.25f,.5f,1,2,4}){
            check(near(size.drag(100-11/zoom,0,12/zoom).getNode().getWidth(),400),"inside reach "+zoom);
            check(size.drag(100+13/zoom,0,12/zoom).getWidths().stream().noneMatch(i->i==2),"outside reach "+zoom);
        }
        var fold=size.drag(218,-50,12);
        check(near(fold.getNode().getWidth(),520) && fold.getWidths().equals(Set.of(3)),"folded width");
        check(!fold.getHeights().contains(3) && near(fold.getNode().getExtra(),0),"folded height");

        // A sampler cannot shrink to a text node, while a text node can grow to a sampler.
        var fixed=new StudioResize(g,sampler).drag(0,-500,1000);
        check(sampler.getHeight()>b.getHeight() && fixed.getHeights().isEmpty() && near(fixed.getNode().getExtra(),0),"minimum height");
        var grow=size.drag(335,sampler.getHeight()-a.getHeight()-5,12).getNode();
        check(near(grow.getWidth(),sampler.getWidth()) && near(grow.getHeight(),sampler.getHeight()),"different types");
        var low=size.drag(-9999,-9999,12).getNode(); var high=size.drag(9999,9999,12).getNode();
        check(low.getWidth()==260 && low.getExtra()==0 && high.getWidth()==700 && high.getExtra()==600,"limits");
        var alone=new StudioResize(new StudioGraph(List.of(a)),a).drag(7,9,12);
        check(near(alone.getNode().getWidth(),307) && near(alone.getNode().getExtra(),59),"only node");

        var saved=StudioGraph.Companion.read(g.replace(both.getNode()).json()).getIndex();
        check(near(saved.get(1).getWidth(),saved.get(2).getWidth()) && near(saved.get(1).getHeight(),saved.get(2).getHeight()),"save and reload");

        var sample=StudioGraph.Companion.read(Files.readString(Path.of(args[0])));
        var open=sample.pin(sample.getIndex().keySet(),false);
        int matched=0;
        for(var n:open.getNodes())for(var m:open.getNodes()){
            if(n.getId()==m.getId() || n.getCollapsed() || m.getCollapsed())continue;
            var r=new StudioResize(open,n).drag(m.getWidth()-n.getWidth(),m.getHeight()-n.getHeight(),12);
            check(r.getNode().getWidth()>=260 && r.getNode().getExtra()>=0 && r.getNode().getExtra()<=600,"sample limits");
            float extra=m.getHeight()-(n.getHeight()-n.getExtra());
            if(extra>=0 && extra<=600){
                check(near(r.getNode().getWidth(),m.getWidth()) && near(r.getNode().getHeight(),m.getHeight()),"sample "+n.getId()+"/"+m.getId());
                matched++;
            }
            check(open.replace(r.getNode()).compile().equals(open.compile()),"generation settings");
        }
        check(matched>0,"sample matches");
        System.out.println("086 passed. Both axes, release, switch off, zoom, locks, folded cards, limits, reload and "+matched+" example pairs.");
    }
}

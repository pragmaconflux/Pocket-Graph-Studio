import com.abrah.nightmare.*;
import java.util.*;

/** Workflow tabs, image titles and popup spacing. */
class Check089 {
    static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}
    static StudioTabs tabs=StudioTabs.INSTANCE;
    static ImageTitle titles=ImageTitle.INSTANCE;
    static StudioGraph starter(){return StudioGraph.Companion.starter(new PocketComfy.Plan("a quiet harbor",512,512,42));}
    static WorkTab tab(int id,StudioGraph g,StudioGraph saved,String name,boolean library){
        return new WorkTab(id,g,saved,name,library,List.of(),List.of());
    }
    static void edges(int before,int after,int... v){
        int[] got=PopupSpace.INSTANCE.edges(v[0],v[1],v[2],v[3],v[4],v[5]);
        check(got[0]==before && got[1]==after,Arrays.toString(v)+" gave "+Arrays.toString(got));
    }
    public static void main(String[] args){
        var a=starter();
        var b=a.duplicate(a.getNodes().get(0).getId());
        // Names, and where an opened workflow goes.
        check(tabs.unique("Cat",List.of("Cat","Cat 2")).equals("Cat 3"),"numbered name");
        check(tabs.unique("  ",List.of()).equals("Untitled"),"blank name");
        var full=new ArrayList<WorkTab>();
        for(int i=1;i<=StudioTabs.LIMIT;i++)full.add(tab(i,b,b,"T"+i,false));
        check(tabs.place(full,0)==-1,"ninth tab refused");
        check(tabs.place(full.subList(0,3),1)==3,"new tab at the end");
        // Closing keeps the same workflow in view where it can.
        check(tabs.afterClose(4,2,0)==1,"closed on the left");
        check(tabs.afterClose(4,1,3)==1,"closed on the right");
        check(tabs.afterClose(4,3,3)==2,"closed the last");
        check(tabs.afterClose(1,0,0)==0,"closed the only one");
        // Every open workflow survives a restart with its own name and state.
        var open=List.of(tab(1,a,a,"One",true),tab(2,b,a,"Two",false));
        check(!open.get(0).getDirty() && open.get(1).getDirty(),"dirty");
        var back=tabs.read(tabs.write(open,1));
        check(back.getSecond()==1 && back.getFirst().size()==2,"active tab kept");
        for(int i=0;i<2;i++){
            var x=open.get(i);var y=back.getFirst().get(i);
            check(x.getName().equals(y.getName()) && x.getLibrary()==y.getLibrary() && x.getDirty()==y.getDirty()
                && x.getGraph().json().equals(y.getGraph().json()),"restored "+x.getName());
        }
        // Drafts from before 0.8.9 have no names.
        var old=tabs.read(new org.json.JSONObject().put("current",0).put("graphs",new org.json.JSONArray(List.of(a.json(),b.json())))
            .put("dirty",new org.json.JSONArray(List.of(false,true))).toString());
        check(old.getFirst().get(0).getName().equals("Untitled") && old.getFirst().get(1).getName().equals("Untitled 2"),"old draft");
        // Saving over a workflow open elsewhere must not leave two tabs claiming it.
        var saved=tabs.saved(List.of(tab(1,a,a,"One",true),tab(2,b,null,"Two",false)),2,"One",b);
        check(saved.get(1).getLibrary() && !saved.get(1).getDirty(),"saved tab");
        check(!saved.get(0).getLibrary() && saved.get(0).getDirty() && !saved.get(0).getName().equals("One"),"replaced tab");
        check(tabs.deleted(saved,"One").get(1).getDirty(),"deleted workflow is unsaved");
        check(tabs.renamed(saved,"One","New").get(1).getName().equals("New"),"renamed");
        // Titles.
        for(var ok:List.of("Quiet harbor","Mia's cat (2)","東京 1"))check(titles.valid(ok),ok);
        for(var no:List.of("","../bad",".hidden","a/b","---","x".repeat(49)))check(!titles.valid(no),"allowed "+no);
        check(titles.renamed("Old-20261225-101112.png","Quiet harbor").equals("Quiet_harbor-20261225-101112.png"),"keeps date");
        check(titles.renamed("Old-20261225-101112 (1).png","New").equals("New-20261225-101112.png"),"drops copy number");
        // Popups. Screen 3120 px, 100 px status bar, 130 px gesture bar.
        edges(100,130, 0,3120,100,2990,3120,0);      // window covers the screen
        edges(0,230, 100,3120,100,2990,2990,0);      // pushed below the status bar: the cut-off buttons
        edges(100,1300, 0,3120,100,2990,3120,1300);  // keyboard open
        edges(0,0, 400,2000,100,2990,2400,0);        // already clear
        edges(100,130, 0,3120,100,2990,0,0);         // window not measured yet
        System.out.println("tabs, image titles and popup spacing");
    }
}

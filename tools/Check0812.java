import com.abrah.nightmare.*;
import java.util.*;

/** The queue count, Advanced Prompt switches and images, the default workflow, notes and picture history. */
class Check0812 {
    static void is(int started,int waiting,String want){
        String got=QueueCount.INSTANCE.label(started,waiting);
        if(!got.equals(want))throw new AssertionError(started+"+"+waiting+": "+got);
    }
    static void has(PromptSheet s,String text,boolean want){
        if(s.compile(List.of()).contains(text)!=want)throw new AssertionError(text+" expected "+want);
    }
    static void switches(){
        var s=PromptSheet.Companion.read("{\"ids\":\"1\",\"s1.race\":\"robot\",\"s1.face\":\"blue eyes\",\"s1.color\":\"silver\",\"s1.headwear\":\"red hat\",\"s1.upper\":\"brown coat\"}");
        String[][] parts={{"basics","robot"},{"appearance","blue eyes"},{"hair","silver"},{"clothes","red hat"},{"headwear","red hat"}};
        for(var p:parts){
            var off=PromptSheet.Companion.read(s.set("off:s1."+p[0],"1").json());   // survives saving
            for(var q:parts)has(off,q[1],!q[1].equals(p[1]));
            has(off,"brown coat",!p[0].equals("clothes"));
            has(off.set("off:s1."+p[0],""),p[1],true);                              // text comes back
        }
        has(s.set("off:s1.headwear","1"),"headwear",false);                         // its name goes too
    }
    static StudioGraph attach(StudioGraph g,String key){
        var n=g.getIndex().get(5);
        var a=StudioAdvancedKt.attachReference(g,n,key);
        if(!g.getIndex().containsKey(a.getNode().getId()))g=g.add(StudioType.REFERENCE,0,0);
        g=Check070.set(g,5,"target"+a.getSlot(),key);
        return g.connect(a.getNode().getId(),5,StudioPipelineKt.getReferencePorts().get(a.getSlot()));
    }
    static void is(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    static void references(){
        for(var k:List.of("s1","s1.face","s1.hair","s1.headwear","scene","environment"))is(StudioAdvancedKt.takesImage(k),k+" takes an image");
        for(var k:List.of("s1.age","s1.gender","s2.race","light","camera","mood","quality")){
            is(!StudioAdvancedKt.takesImage(k),k+" is text only");
            is(PromptSheet.Companion.read("").add(null).targets().containsKey(k),k+" still opens from older workflows");
        }
        var g=StudioGraph.Companion.starter(new PocketComfy.Plan("",512,512,42));
        g=g.replace(new StudioNode(5,StudioType.ADVANCED,0,0)).connect(2,5,"clip");
        int before=g.getNodes().size();
        g=attach(g,"s1.headwear");
        is(g.getNodes().size()==before+1 && g.getIndex().get(5).getIns().containsKey("reference"),"added and connected");
        var hat=g.getIndex().get(5).getIns().get("reference");
        is(g.name(g.getIndex().get(hat)).equals("Headwear reference"),"named for its section");
        is(StudioGraph.Companion.read(g.json()).name(g.getIndex().get(hat)).equals("Headwear reference"),"name after reopening");
        is(attach(g,"s1.headwear").getNodes().size()==before+1,"same field keeps its node");
        g=attach(attach(g,"s1.face"),"s1.hair");
        is(g.getNodes().size()==before+3,"three nodes");
        var moved=Check070.set(g,5,"target0","s1.hands");
        is(moved.name(moved.getIndex().get(hat)).equals("Hands reference"),"name follows its section");
        var two=Check070.set(g,5,"builder",PromptSheet.Companion.read("").add(null).json());
        is(two.name(two.getIndex().get(hat)).equals("Headwear reference · Subject 1"),"name with two subjects");
        is(attach(g,"s1.upper").getNodes().size()==before+3,"an empty node is reused");
        for(var port:StudioPipelineKt.getReferencePorts())g=Check070.set(g,g.getIndex().get(5).getIns().get(port),"photo","a".repeat(64));
        try{StudioAdvancedKt.attachReference(g,g.getIndex().get(5),"s1.upper");}
        catch(IllegalArgumentException full){return;}
        throw new AssertionError("a fourth image should be refused");
    }
    static void workflow(){
        var g=StudioGraph.Companion.starter();
        var at=g.getIndex();
        is(at.get(6).value("text").equals(StudioDefault.NEGATIVE) && at.get(5).value("builder").equals(StudioDefault.SHEET),"default prompts");
        is(at.get(16).getSkipped() && at.get(16).getBypassed(),"detail starts off");
        for(var n:g.getNodes())is(n.getKind()!=StudioType.UPSCALE && n.getKind()!=StudioType.REFINE,"no upscaling");
        var run=StudioPipelineKt.pipeline(g);
        is(run.getFirst().getWidth()==512 && run.getFirst().getHeight()==512,"512 x 512");
        is(run.getStages().isEmpty() && run.getSave(),"one picture, saved, no extra stages");
        is(StudioGraph.Companion.read(g.json()).equals(g),"reopens the same");
        is(StudioTabs.INSTANCE.unused(new WorkTab(1,g,null,"Untitled",false,List.of(),List.of())),"an untouched tab is reused");
        var note=at.get(11);
        is(note.value("note").contains("OPTIONAL, OFF BY DEFAULT") && note.value("note").contains("ADDING MODELS"),"guide");
        int lines=0;for(var line:note.value("note").split("\n",-1))lines+=Math.max(1,(line.length()+94)/95);
        is(lines<=(int)((note.getHeight()-note.getFieldTop()-20)/16.5f),"guide fits its card: "+lines);
        is("note".equals(note.fieldAt(note.getFieldTop()+5)),"tap opens the note");
        var edited=Check070.set(g,11,"note","mine \"quoted\"\nsecond line");
        is(StudioGraph.Companion.read(edited.json()).getIndex().get(11).value("note").equals("mine \"quoted\"\nsecond line"),"note after reopening");
        is(StudioPipelineKt.pipeline(edited).equals(run),"a note never changes the picture");
        is(StudioWorkspaceKt.nodeCategories("notes").values().stream().anyMatch(l->l.contains(StudioType.NOTE)),"notes can be found");
        is(PictureFactsKt.pictureFacts(g).equals("512 × 512  ·  "+at.get(8).value("steps")+" steps  ·  CFG "+at.get(8).value("cfg")+"  ·  seed 170593567"),"history settings");
        is(PictureFactsKt.savedAt("20260102-150405-123.json").equals("Jan 2, 3:04 PM") && PictureFactsKt.savedAt("other.json").isEmpty(),"history date");
    }
    public static void main(String[] args) {
        switches();
        references();
        workflow();
        is(0,0,"Queue");            // idle
        is(1,0,"Queue");            // one image on its own
        for(int i=1;i<=5;i++)is(i,5-i,"Queue · "+(5-i)+"/5");
        is(2,4,"Queue · 4/6");      // one more added while the second runs
        is(2,2,"Queue · 2/4");      // one waiting job removed
        if(!QueueCount.INSTANCE.spoken(1,4).equals("Queue, 4 of 5 still waiting"))throw new AssertionError("spoken");
        System.out.println("queue count, section switches, attached images, default workflow, notes and history");
    }
}

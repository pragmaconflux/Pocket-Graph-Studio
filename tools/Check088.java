import com.abrah.nightmare.*;
import static com.abrah.nightmare.StudioPromptKt.*;
import java.nio.*;
import java.nio.file.Files;
import java.util.*;
import org.json.JSONObject;

/** Run with the Advanced Prompt JSON. Covers LoRA trigger words from the node to the final prompt. */
class Check088 {
    static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}
    static StudioGraph set(StudioGraph g,int id,String k,String v){return Check080.set(g,id,k,v);}
    static String positive(StudioGraph g){return g.compile().getPositive();}
    static StudioGraph lora(StudioGraph g,String file,String words){
        g=g.insertLora(0,0);
        int id=g.getNodes().getLast().getId();
        return set(set(set(g,id,"lora",file),id,"enabled","on"),id,"trigger",words);
    }
    static String stated(String header)throws Exception{
        var f=Files.createTempFile("check088",".safetensors");
        try{
            var h=header.getBytes("UTF-8");
            Files.write(f,ByteBuffer.allocate(8+h.length).order(ByteOrder.LITTLE_ENDIAN).putLong(h.length).put(h).array());
            return statedTrigger(f.toFile());
        }finally{Files.delete(f);}
    }
    public static void main(String[] args)throws Exception{
        // Words already present, in any case or as part of a weight, are not repeated.
        check(withTriggers("a cat",List.of("ohwx"),"").equals("ohwx, a cat"),"added in front");
        check(withTriggers("a cat",List.of("","  , "),"").equals("a cat"),"blank");
        check(withTriggers("An OHWX cat",List.of("ohwx"),"").equals("An OHWX cat"),"any case");
        check(withTriggers("an (ohwx:1.2) cat",List.of("ohwx"),"").equals("an (ohwx:1.2) cat"),"weighted");
        check(withTriggers("a category",List.of("cat"),"").equals("cat, a category"),"whole words only");
        check(withTriggers("ink wash hills",List.of(" ohwx,\n ink  wash ,"),"").equals("ohwx, ink wash hills"),"only the missing part");
        check(withTriggers("hills",List.of("ohwx, ink","ink, sks"),"").equals("ohwx, ink, sks, hills"),"shared by two LoRAs");
        check(withTriggers("hat",List.of("(red coat, hat:1.2)"),"").equals("(red coat, hat:1.2), hat"),"group kept whole");
        check(withTriggers("two people",List.of("ohwx man"),"an ohwx man waving").equals("two people"),"already in a region");
        check(withTriggers("a cat",List.of("c++ $1 [x]"),"").equals("c++ $1 [x], a cat"),"symbols");

        // Only a file that states a trigger phrase counts as needing one.
        check(stated("{\"__metadata__\":{\"modelspec.trigger_phrase\":\" ohwx ink \"}}").equals("ohwx ink"),"stated in the file");
        check(stated("{\"__metadata__\":{\"format\":\"pt\"}}").isEmpty() && stated("{}").isEmpty() && stated("not json").isEmpty(),"none stated");
        check(stated("{\"__metadata__\":{\"modelspec.trigger_phrase\":\""+"x".repeat(1001)+"\"}}").isEmpty(),"overlong phrase");

        var base=StudioGraph.Companion.starter(new PocketComfy.Plan("a quiet harbor",512,512,42));
        check(positive(base).equals("a quiet harbor"),"unchanged without words");
        var one=lora(base,"ink.safetensors","ohwx ink");
        int id=one.getNodes().getLast().getId();
        check(positive(one).equals("ohwx ink, a quiet harbor"),"reaches the prompt");
        check(one.compile().getNegative().equals(base.compile().getNegative()),"negative untouched");
        check(one.getIndex().get(5).value("text").equals("a quiet harbor"),"typed prompt untouched");
        check(positive(set(one,id,"enabled","off")).equals("a quiet harbor"),"bypassed");
        check(positive(set(one,id,"strength","0")).equals("a quiet harbor"),"zero strength");
        check(positive(set(one,id,"strength","-1")).startsWith("ohwx ink"),"negative strength");
        check(positive(one.add(StudioType.LORA,0,0)).equals(positive(one)),"disconnected LoRA");
        var two=lora(one,"face.safetensors","sks");
        check(positive(two).equals("ohwx ink, sks, a quiet harbor"),"chain order");
        check(two.compile().getAdapters().size()==2,"adapters kept");
        var choice=set(set(one,id,"trigger","{red|blue} ink"),5,"text","a {calm|wild} sea");
        check(positive(choice).matches("(red|blue) ink, a (calm|wild) sea") && positive(choice).equals(positive(choice)),"choices follow the seed");
        check(positive(choice).endsWith(positive(set(choice,id,"trigger",""))),"words do not change other choices");
        Check080.reject(()->set(one,id,"trigger","x".repeat(1001)).compile());
        Check080.reject(()->set(set(one,id,"trigger","y".repeat(900)),5,"text","x".repeat(65_000)).compile());

        // Saved with the workflow. Older files have no words, and the card keeps its size until some are set.
        var again=Check080.reload(one);
        check(again.getIndex().get(id).value("trigger").equals("ohwx ink") && positive(again).equals(positive(one)),"saved");
        var json=new JSONObject(one.json());
        var nodes=json.getJSONArray("nodes");
        for(int i=0;i<nodes.length();i++){
            var n=nodes.getJSONObject(i);
            if(n.getInt("id")==id)check(n.getJSONArray("widgets_values").length()==2,"desktop values unchanged");
            n.remove("studioTrigger");
        }
        var older=StudioGraph.Companion.read(json.toString());
        check(older.getIndex().get(id).value("trigger").isEmpty() && positive(older).equals("a quiet harbor"),"older workflow");
        float small=older.getIndex().get(id).getHeight(), tall=one.getIndex().get(id).getHeight();
        check(small==54+27+34*3 && tall==small+34,"card size");
        float row=one.getIndex().get(id).getFieldTop()+3*34+5;
        check("trigger".equals(one.getIndex().get(id).fieldAt(row)) && older.getIndex().get(id).fieldAt(row)==null,"tap target");

        // A layout pasted into the prompt keeps only its caption, so the words go inside it.
        var pasted="{\"summary\":{\"caption\":\"a harbor\"},\"items\":[{\"label\":\"object\",\"caption\":\"boat\",\"bbox\":[64,64,256,320]}],\"width\":512,\"height\":512}";
        var plain=set(older,5,"text",pasted);
        var before=MossLayout.INSTANCE.forRender("",positive(plain),512,512);
        var after=MossLayout.INSTANCE.forRender("",positive(set(plain,id,"trigger","ohwx ink")),512,512);
        check(after!=null && after.equals(before.replace("a harbor","ohwx ink, a harbor")) && !after.equals(before),"pasted layout");
        var region=StudioRegionsKt.appendRegion(one);
        int box=region.getNodes().getLast().getId();
        check(positive(set(region,box,"phrase","a red boat")).startsWith("ohwx ink"),"with regions");
        check(positive(set(region,box,"phrase","ohwx ink boat")).equals("a quiet harbor"),"region already has them");

        // The four-step Advanced Prompt example, including its later passes.
        var example=Check084.read(args[0]);
        var styled=lora(example,"ink.safetensors","ohwx ink");
        check(positive(styled).equals("ohwx ink, "+positive(example)),"advanced prompt");
        check(positive(Check080.reload(styled)).equals(positive(styled)),"advanced prompt saved");
        System.out.println("088 passed. Trigger words: stated phrase, matching, bypass, strength, chain, choices, limits, save, older files, layouts, regions and Advanced Prompt.");
    }
}

import com.abrah.nightmare.*;
import java.nio.file.*;
import java.util.*;
import static com.abrah.nightmare.StudioAdvancedKt.*;

/** Run with the Advanced Prompt JSON. Optional second argument writes the validated example. */
class Check082 {
    static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    public static void main(String[] args)throws Exception {
        var original=StudioGraph.Companion.read(Files.readString(Path.of(args[0])));
        var sheet=original.getIndex().get(5).getSheet();
        var blank=sheet.set("s1.age"," ").set("s1.gender","").set("s1.race","  ");
        check(Check080.sheet(original,blank).compile().equals(original.compile()),"unused fields changed prompt");
        var inputs=sheet.set("s1.age","early thirties").set("s1.gender","woman").set("s1.race","Black")
            .set("s2.age","47").set("s2.gender","man").set("s2.race","Asian");
        var edited=Check080.reload(Check080.sheet(original,inputs));
        var prompt=edited.compile().getPositive();
        check(prompt.contains("Subject 1 — age – early thirties, gender – woman, race – Black, hairstyle – short curls"),"first subject");
        check(prompt.contains("Subject 2 — age – 47, gender – man, race – Asian, hairstyle – long braid"),"second subject");
        var values=edited.getIndex().get(5).getSheet();
        check(values.equals(inputs),"saved values");
        var copy=values.add(1);
        check(copy.subject(3).equals(values.subject(1)) && copy.set("s3.age","55").get("s1.age").equals("early thirties"),"independent duplicate");
        check(sheet.applySubject(2,values.subject(1)).subject(2).equals(values.subject(1)),"preset");
        check(!values.set("off:s1","1").set("scene","").compile(List.of()).contains("early thirties"),"disabled subject");
        check(values.set("w:s1.age","1.2").compile(List.of()).contains("(early thirties:1.2)"),"weight");
        check(values.set("expand","1").compile(List.of()).contains("Subject 1 [age – early thirties"),"expansion");
        for(var k:List.of("age","gender","race")){
            String key="s1."+k;
            var connected=Check080.set(Check080.set(edited,5,"target0",key),11,"photo","a".repeat(64));
            var saved=Check080.reload(connected);
            check(saved.compile().getPositive().contains("Use image 1 for "+values.targets().get(key)+" only."),"image target "+key);
            var deleted=planSubjectRemoval(saved,saved.getIndex().get(5),1);
            check(deleted.getDisconnected().contains(11) && deleted.getDraft().getSheet().get(key).isEmpty(),"delete "+key);
        }
        var round=Check080.reload(original);
        check(round.compile().equals(original.compile()),"workflow round trip");
        if(args.length>1)Files.writeString(Path.of(args[1]),new org.json.JSONObject(round.json()).toString(2));
        System.out.println("082 passed. Blank fields, two subjects, edit, duplication, presets, disabling, weighting, expansion, image targets and deletion.");
    }
}

import com.abrah.nightmare.*;
import java.util.*;

/** Height, breast size and butt size in Advanced Prompt, at any age. */
class Check092 {
    static void is(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    static String text(PromptSheet s){return s.compile(List.of());}
    static PromptSheet aged(PromptSheet s,String age){return s.set("s1.age",age);}
    public static void main(String[] args){
        var old=PromptSheet.Companion.read("{\"ids\":\"1\",\"s1.age\":\"adult\",\"s1.body\":\"slim\",\"s1.skin\":\"freckles\"}");
        is(text(old).equals("Subject 1 \u2014 age \u2013 adult, body type \u2013 slim, skin \u2013 freckles"),"older prompts are unchanged: "+text(old));
        var s=PromptSheet.Companion.read(old.set("s1.height","tall").set("s1.chest","large").set("s1.butt","round").json());
        is(text(s).equals("Subject 1 \u2014 age \u2013 adult, height \u2013 tall, body type \u2013 slim, breast size \u2013 large, butt size \u2013 round, skin \u2013 freckles"),text(s));
        for(var k:List.of("height","chest","butt")){
            is(!StudioAdvancedKt.takesImage("s1."+k),k+" is text only");
            is(s.targets().containsKey("s1."+k),k+" has a name");
            is(!text(s.set("off:s1."+k,"1")).contains(s.get("s1."+k)),k+" switches off");
            is(!text(s.set("off:s1.appearance","1")).contains(s.get("s1."+k)),k+" follows Appearance");
        }
        is(text(s.set("w:s1.butt","1.3")).contains("butt size \u2013 (round:1.3)"),"weight");
        is(text(s.add(1)).contains("Subject 2 \u2014 age \u2013 adult, height \u2013 tall"),"duplicate copies them");
        for(var age:List.of("","18","25","Adult","young adult","mid-20s","21 years old","40s","elderly","nineteen",
                            "17","16 years old","8","teen","Teenager","late teens","child","seventeen","5-year-old","little girl")){
            var t=text(aged(s,age));
            is(t.contains("breast size") && t.contains("butt size") && t.contains("height \u2013 tall"),"kept at any age: "+age);
            is(aged(s,age).get("s1.chest").equals("large"),"typed text is kept");
        }
        is(text(aged(s,"").set("s1.body","15-year-old, slim")).contains("butt"),"age written in another field changes nothing");
        var two=aged(s.add(1),"child");
        is(text(two).split("breast size",-1).length==3,"each subject keeps its own");
        System.out.println("092 passed. Height, breast size, butt size, switches, weights and duplicates at any age.");
    }
}

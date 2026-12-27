import com.abrah.nightmare.*;
import java.io.File;
import java.nio.file.*;
import java.util.*;

/** The results table: complete rows, plain settings only, and a size limit. */
class Check0811 {
    static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}
    public static void main(String[] args) throws Exception {
        var e=StudioEvidence.INSTANCE;
        var refine=new LinkedHashMap<String,String>(Map.of("scale","1.5","denoise","0.28","tile","768","filter","Neural"));
        // Values that must never reach a log someone shares.
        for(var k:List.of("photo","mask","fillColor","control","phrase","text","prefix","lora"))refine.put(k,"SECRET");
        refine.put("device","CPU | C:\\Users\\name\\private picture of someone.png");
        String node=e.node("REFINE",refine,1024,1024,1536,1536,90000);
        check(node.startsWith("REFINE 1024x1024 → 1536x1536 scale=1.5 denoise=0.28 tile=768 filter=Neural"),node);
        check(node.endsWith("90.0s"),node);
        check(!node.contains("SECRET") && !node.contains("\\") && !node.contains("|") && !node.contains("private"),"leaked: "+node);
        check(node.contains("device=other"),"unknown text replaced: "+node);
        for(var type:StudioType.values())check(!e.settings(type.getDefaults()).contains("other"),"default missing from the list: "+type);
        int width=e.getHeader().split("\n")[0].split("\\|").length-2;
        var cells=new ArrayList<String>(Collections.nCopies(width,"a|b"));
        while(true){try{e.row(cells);break;}catch(IllegalArgumentException x){if(cells.size()>40)throw x;cells.add("");}}
        String row=e.row(cells);
        long bars=row.chars().filter(c->c=='|').count();
        for(var h:e.getHeader().split("\n"))check(h.chars().filter(c->c=='|').count()==bars,"columns line up");
        boolean refused=false;
        try{e.row(List.of("one"));}catch(IllegalArgumentException x){refused=true;}
        check(refused,"short row refused");
        File f=Files.createTempFile("runs",".txt").toFile();
        try{
            for(int i=0;i<StudioEvidence.LIMIT+5;i++)e.add(f,"| "+i+" |");
            var lines=Files.readAllLines(f.toPath());
            check(lines.size()==StudioEvidence.LIMIT && lines.get(0).equals("| 5 |"),"keeps the newest "+lines.size());
            check(e.table(f).startsWith(e.getHeader()+"\n| 5 |"),"table");
        }finally{f.delete();}
        System.out.println("results table: columns, privacy and limit");
    }
}

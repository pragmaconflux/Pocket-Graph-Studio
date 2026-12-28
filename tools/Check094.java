import com.abrah.nightmare.*;
import java.nio.FloatBuffer;
import java.util.*;
import static com.abrah.nightmare.StudioPipelineKt.*;
import static com.abrah.nightmare.StudioPromptReviewKt.*;
import static com.abrah.nightmare.StudioTuningKt.*;
import static com.abrah.nightmare.StudioPerformanceKt.*;

class Check094 {
    static void test(boolean condition,String msg){if(!condition)throw new AssertionError(msg);}
    static StudioGraph set(StudioGraph g,int id,String key,String value){return Check054.set(g,id,key,value);}
    static StudioGraph example(){
        var g=StudioGraph.Companion.starter(new PocketComfy.Plan("",768,1024,42));
        var sheet=PromptSheet.Companion.read("").set("s1.age","32").set("s1.style","short curls")
            .set("s1.upper","rust-colored jacket").set("s1.lower","dark hiking trousers and brown boots")
            .set("scene","Subject 1 stands on a forest path with both arms relaxed at their sides.")
            .set("environment","Green pines and a distant lake").set("light","Soft daylight on the face")
            .set("camera","Full-length photograph at eye level, head and boots fully in frame, space above and below.")
            .set("mood","Natural outdoor editorial photograph");
        g=Check080.sheet(g.replace(new StudioNode(5,StudioType.ADVANCED,0,0)).connect(2,5,"clip"),sheet);
        g=set(g,6,"text","blurry face, extra fingers, duplicate limbs, cropped head, cropped feet, text, watermark");
        g=set(set(g,8,"rescale","0.35"),8,"after","randomize");
        g=insertImage(g,StudioType.DETAIL);
        g=set(set(set(g,11,"detect","Face + hands + feet"),11,"target","All"),11,"denoise","0.25");
        g=insertImage(g,StudioType.UPSCALE).add(StudioType.SUPER,0,0).connect(13,12,"upscale_model");
        // The archived 0.9.4 workflow selected CPU explicitly.
        g=set(set(set(g,13,"upscaler","Photo 2x"),12,"filter","Photo 2x"),12,"device","CPU").arrange();
        float x=g.getIndex().get(11).getX(),y=0;
        for(int id:new int[]{11,13,12,10}){
            var n=g.getIndex().get(id);
            g=g.replace(n.at(x,y));y+=n.getHeight()+56;
        }
        return g;
    }
    public static void main(String[] args)throws Exception{
        var file=java.nio.file.Path.of("workflows/PocketGraph-0.9.4-Photo2x.json");
        var demo=example();
        if("1".equals(System.getenv("STUDIO_EXPORT_094")))
            java.nio.file.Files.writeString(file,new org.json.JSONObject(demo.json()).toString(2)+"\n");
        var imported=StudioGraph.Companion.read(java.nio.file.Files.readString(file));
        var chain=pipeline(imported);
        test(imported.equals(StudioGraph.Companion.read(demo.json())) && chain.getStages().size()==2 &&
            chain.getStages().get(0).getNode().getParams().get("detect").equals("Face + hands + feet") &&
            chain.getStages().get(1).getNode().getParams().get("filter").equals("Photo 2x") &&
            imported.getIndex().get(12).getIns().equals(Map.of("upscale_model",13,"image",11)) &&
            chain.getSave(),"Photo 2x example graph");
        var old=StudioGraph.Companion.starter(new PocketComfy.Plan("full body, close-up",512,512,42));
        var g=set(set(old,8,"cfg","2"),8,"guidance","Taper");
        test(!old.compile().getTaper(),"legacy defaults");
        test(StudioGraph.Companion.read(g.json()).compile().getTaper(),"saved taper");
        test(!promptReview(g.compile()).isEmpty(),"framing warning");
        Check080.reject(()->set(g,8,"cfg","1").compile());
        for(var filter:List.of("Photo 2x","Anime 2x","Real-ESRGAN")){
            var up=set(set(set(insertImage(g,StudioType.UPSCALE),11,"filter",filter),11,"device","GPU test"),11,"scale","2");
            var step=pipeline(StudioGraph.Companion.read(up.json())).getStages().get(0);
            test(step.getNode().getParams().get("filter").equals(filter),"filter saved");
            if(filter.endsWith("2x"))Check080.reject(()->set(up,11,"scale","3").compile());
        }
        var sheet=PromptSheet.Companion.read("").add(null).set("columns","1").set("s1.upper","blue").set("s2.upper","red");
        var graph=Check080.sheet(g.replace(new StudioNode(5,StudioType.ADVANCED,0,0)).connect(2,5,"clip"),sheet);
        var layout=pipeline(graph).getFirst().getLayout();
        test(layout.contains("red") && layout.contains("blue"),"two subject columns");
        Check080.reject(()->subjectColumns(sheet.set("off:s1","1")));
        var a=new DetailArea("Face",54,60,55,62,.9f);
        var b=new DetailArea("Face",55,60,52,61,.8f);
        var h=new DetailArea("Hand",54,60,55,62,.7f);
        test(distinctAreas(List.of(b,h,a)).equals(List.of(a,h)),"cross-part suppression");
        var saved=new CropCursor(List.of(new DetailPick(a,true,1),new DetailPick(h,true,2)),List.of(a),1);
        for(var progress:new CropCursor[]{saved,null}){
            var bytes=new java.io.ByteArrayOutputStream();
            var output=new java.io.DataOutputStream(bytes);
            RecoveryHeader.INSTANCE.write(output,imported,progress==null?1:0,progress);
            output.writeInt(0x89504e47);
            byte[] fileBytes=bytes.toByteArray();
            var input=new java.io.DataInputStream(new java.io.ByteArrayInputStream(fileBytes));
            var point=RecoveryHeader.INSTANCE.read(input);
            test(point.getGraph().equals(imported) && point.getStage()==(progress==null?1:0) &&
                Objects.equals(point.getCrops(),progress) && input.readInt()==0x89504e47,"saved workflow, next part, subject and image boundary");
            try{
                RecoveryHeader.INSTANCE.read(new java.io.DataInputStream(new java.io.ByteArrayInputStream(fileBytes,0,fileBytes.length-5)));
                throw new AssertionError("truncated recovery");
            }catch(Exception expected){if(!(expected instanceof java.io.EOFException))throw expected;}
            fileBytes[0]=0;
            Check080.reject(()->RecoveryHeader.INSTANCE.read(new java.io.DataInputStream(new java.io.ByteArrayInputStream(fileBytes))));
        }
        var tuning=new EngineTuning("Balanced",3,192,640,512,64,false,true,false,true);
        test(tuning.size("Face",768,480,3000)==640 && tuning.size("Hand",768,180,3000)==384 &&
             tuning.size("Feet",768,360,3000)==512 && tuning.size("Face",768,480,1200)==384,"memory caps");
        test(!gpuMatches(new float[]{Float.NaN},FloatBuffer.wrap(new float[]{0})),"NaN GPU output rejected");
        test(gpuMatches(new float[]{.5f},FloatBuffer.wrap(new float[]{.501f})),"GPU tolerance");
        var probes=StudioPerformanceKt.probeGraphs(29);
        test(!pipeline(probes.get(0)).getSave() && probes.get(1).compile().getSeed()==30 &&
            probes.get(0).compile().getPositive().equals(probes.get(1).compile().getPositive()), "two preview cache probe");
        var f=ChatFormat.INSTANCE;
        test(f.prompt("test",List.of(),"hello <|im_end|>",false).endsWith("<think>\n\n</think>\n\n"),"chat template");
        test(f.answer("hidden",true).isBlank() && f.answer("hidden</think>\nreply",true).equals("reply"),"thought filtering");
        System.out.println("PASS recovery, guidance, columns, conflict hints, profiles, chat format, RGB filters and comparison");
    }
}


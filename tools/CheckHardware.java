import com.abrah.nightmare.*;
import java.nio.FloatBuffer;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;
import static com.abrah.nightmare.StudioPipelineKt.*;

class CheckHardware {
    static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    static class Simulated implements ImagePlatform {
        int npu, cpu, gpu, active;
        boolean ready=true, cancelled, verified;
        String fault="";
        final Map<String,ImageTiming> saved=new HashMap<>();
        public boolean ready(){return ready;}
        public List<ImageTiming> times(){return List.copyOf(saved.values());}
        public void save(List<ImageTiming> times){for(var t:times)saved.put(t.getDevice(),t);}
        public boolean verified(String d){return verified;}
        public void markVerified(String d){verified=true;}
        public void log(String text,boolean result){}
        public ImageRunner open(String device,ByteBuffer in,FloatBuffer out){
            if(device.equals("NPU") && fault.equals("unsupported"))throw new IllegalStateException();
            active++;
            return new ImageRunner(){
                public void infer(ByteBuffer data,FloatBuffer result){
                    if(device.equals("CPU"))cpu++;
                    if(device.equals("GPU"))gpu++;
                    float v=data.getFloat(0);
                    if(device.equals("NPU")){
                        npu++;
                        if(fault.equals("cancel")){cancelled=true;throw new IllegalStateException();}
                        if(fault.equals("disconnect"))throw new IllegalStateException();
                        if(fault.equals("wrong"))v+=1f;
                        if(fault.equals("nan"))v=Float.NaN;
                    }
                    result.clear();
                    while(result.hasRemaining())result.put(v);
                    result.flip();
                }
                public void close(){active--;}
            };
        }
        ImageExecution task(String device){
            return new ImageExecution(new ImageNetwork("movenet",192),1,device,()->cancelled,this);
        }
    }

    static void exercise(){
        for(String problem:List.of("unsupported","wrong","nan","disconnect")){
            var sim=new Simulated();
            sim.fault=problem;
            try(var work=sim.task("NPU")){
                work.getInput().put(0,.375f);work.run();
                check(work.getDevice().equals("CPU") && work.getOutput().get(0)==.375f,problem);
            }
            check(!sim.saved.get("NPU").getValid() && sim.active==0,"rejected session leaked");
        }
        var sim=new Simulated();
        try(var work=sim.task("NPU")){
            work.getInput().put(0,.3f);work.run();
            check(sim.npu==1 && sim.cpu==1 && sim.verified,"CPU verification");
            sim.fault="disconnect";
            work.getInput().put(0,.875f);work.run();
            check(work.getOutput().get(0)==.875f,"retry current input");
            work.run();
            check(sim.npu==2 && sim.cpu==3,"remain on fallback");
        }
        check(sim.active==0,"failure cleanup");
        sim=new Simulated();
        sim.fault="cancel";
        try(var work=sim.task("NPU")){
            work.run();
            throw new AssertionError("cancellation ignored");
        }catch(IllegalStateException ex){check(sim.cancelled && sim.saved.isEmpty() && sim.cpu==0,"cancel retried or saved");}
        check(sim.active==0,"cancel cleanup");
        sim=new Simulated();
        sim.ready=false;
        try(var work=sim.task("Auto")){
            work.run();
            check(sim.cpu==1 && sim.npu==0 && sim.gpu==0 && sim.saved.isEmpty(),"hot device benchmark");
        }
        sim.ready=true;sim.fault="wrong";
        try(var work=sim.task("Auto")){
            work.getInput().put(0,.5f);work.run();
            check(sim.saved.size()==3 && !sim.saved.get("NPU").getValid(),"Auto saved a mismatch");
            check(sim.gpu==4 && sim.npu==1 && sim.cpu==5 && work.getOutput().get(0)==.5f,"Auto samples");
        }
        sim.save(List.of(new ImageTiming("GPU",1,1),new ImageTiming("CPU",5000,1000)));
        try(var work=sim.task("Auto")){
            work.run();
            check(sim.gpu==5 && sim.cpu==5 && sim.npu==1,"cached GPU winner");
        }
        check(sim.active==0,"normal cleanup");
    }
    public static void main(String[] args)throws Exception{
        exercise();
        var cpu=new ImageTiming("CPU",100,80);
        var gpu=new ImageTiming("GPU",20,20);
        var npu=new ImageTiming("NPU",200,5);
        var fail=new ImageTiming("NPU",0,0);
        var all=List.of(cpu,npu,gpu);
        var policy=ImageTiming.Companion;
        check(policy.select(all,1,"Auto").equals("GPU"),"one-shot cost");
        check(policy.select(all,1,"Auto",true).equals("CPU"),"first tile verification cost");
        check(policy.select(all,32,"Auto").equals("NPU"),"many tiles");
        check(policy.select(all,32,"CPU").equals("CPU"),"manual CPU");
        check(policy.select(List.of(cpu,fail,gpu),32,"NPU").equals("CPU"),"rejected route");
        check(policy.select(List.of(cpu,fail),32,"Auto").equals("CPU"),"exclude invalid");
        check(policy.select(List.of(),1,"Auto").equals("CPU"),"empty");
        check(policy.select(List.of(),1,"NPU").equals("NPU"),"explicit trial");
        var model=ImageNetwork.Companion;
        check(model.preference("Auto","GPU test").equals("GPU"),"old GPU setting");
        check(model.preference("NPU","CPU").equals("NPU"),"global override");
        check(model.preference("Auto","CPU").equals("CPU"),"existing CPU workflow");
        var graph=StudioGraph.Companion.starter(new PocketComfy.Plan("",768,1024,42));
        for(var type:List.of(StudioType.UPSCALE,StudioType.REFINE)){
            var stage=insertImage(graph,type);
            check(stage.getIndex().get(11).value("device").equals("Auto"),"new defaults");
            for(String d:model.getRoutes()){
                var changed=Check054.set(stage,11,"device",d);
                check(StudioGraph.Companion.read(changed.json()).getIndex().get(11).value("device").equals(d),"roundtrip "+d);
            }
        }
        var target=Files.createDirectories(Path.of(args[0]));
        var metadata=new ArrayList<String>();
        try(var apk=new ZipFile(args[1])){
            for(var name:List.of("QnnHtp","QnnGpu","QnnHtpPrepare","QnnSystem","QnnHtpV75Stub","QnnHtpV81Stub","QnnHtpV75Skel","QnnHtpV81Skel","onnxruntime","onnxruntime4j_jni"))
                check(apk.getEntry("lib/arm64-v8a/lib"+name+".so")!=null,name);
            var seen=new HashSet<String>();
            for(var id:model.getIds())for(int tile:new int[]{128,160,192,224}){
                var net=model.forTile(id,tile);
                if(!seen.add(net.getKey()))continue;
                var expected=FloatBuffer.allocate(net.getOutputCount());
                var actual=FloatBuffer.allocate(net.getOutputCount());
                actual.put(0,.001f);
                check(net.matches(expected,actual),"roundoff");
                actual.put(net.getOutputCount()-1,.2f);
                check(!net.matches(expected,actual),"outlier");
                actual.put(net.getOutputCount()-1,Float.NaN);
                check(!net.finite(actual) && !net.matches(expected,actual),"nonfinite");
                var entry=apk.getEntry("assets/"+net.getAsset());
                check(entry!=null,"missing model "+id);
                var bytes=apk.getInputStream(entry).readAllBytes();
                var fixed=StaticUpscaler.INSTANCE.fix(net,bytes);
                if(net.getZoom()>1)Files.write(target.resolve(net.getKey()+".onnx"),fixed);
                else check(fixed==bytes,"detection graph modified");
                metadata.add(String.join("|",net.getKey(),net.getAsset(),net.getOutputName(),
                    Arrays.toString(net.getInput()),Arrays.toString(net.getOutput())));
            }
            check(seen.size()==13,"missing shapes");
        }
        Files.write(target.resolve("models.txt"),metadata);
        System.out.println("Processor policy, legacy graphs, tensor checks and APK libraries passed");
    }
}

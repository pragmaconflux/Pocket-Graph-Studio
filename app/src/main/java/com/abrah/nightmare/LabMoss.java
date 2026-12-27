package com.abrah.nightmare;
import java.util.*;
import android.os.Build;
import android.app.ActivityManager;
import org.json.JSONObject;
import static com.abrah.nightmare.Lab.*;
final class LabMoss {
 static volatile String summary="Waiting for engine launch";
 static volatile String timing="No inference timing yet";
 static int mode(){return app==null?0:prefs().getInt("mossProfile",LabPolicy.defaults(Build.SOC_MODEL));}
 static void configure(Map<String,String> env,String model){
  if(app==null||!"moss_image".equals(model))return;
  ActivityManager.MemoryInfo info=new ActivityManager.MemoryInfo();
  app.getSystemService(ActivityManager.class).getMemoryInfo(info);
  // Apply the bounded cache on first use across SoCs. Preserve explicit runtime choices.
  int cacheMode=prefs().contains("mossProfile")?mode():1;
  int cap=LabPolicy.apply(env,model,Build.SOC_MODEL,cacheMode,info.availMem,info.threshold);
  if(cap>0){
   cap=EngineTuning.cacheCap(app,cap);
   env.put("NM_TE_CACHE_MB",Integer.toString(cap));
  }
  summary=(cap==0?"Engine defaults":"Text cache cap "+cap+" MiB")+(env.containsKey("NM_LOWRES")?" • draft requested":"");
  String requested=env.containsKey("NM_MOSS_EXTERN")?"External MOSS • no weights"
   :StudioSubtract.INSTANCE.getActive()!=null?"MOSS GGUF • weights + subtraction"
   :"MOSS GGUF • weights enabled";
  summary+="\nRequested route • "+requested;
 }
 static void previewSettings(JSONObject body){
  try{body.put("show_diffusion_stride",LabPolicy.stride(mode()));}catch(org.json.JSONException ignored){}
 }
 static void timed(long engine,long request){
  timing=String.format(Locale.US,"Last engine call • %s / %.2f s round trip",engine>0?String.format(Locale.US,"%.2f s inference",engine/1000.):"unreported",request/1000.);
 }
}

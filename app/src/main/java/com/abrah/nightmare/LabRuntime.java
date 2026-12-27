package com.abrah.nightmare;
import android.app.*;
import android.content.*;
import android.os.*;
import android.graphics.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static com.abrah.nightmare.Lab.*;

final class LabRuntime {
 static volatile Bitmap frame;
 static volatile boolean monitorOpen;
 static volatile boolean active;
 static volatile double editSpeed=Double.NaN;
 static double speed(double normal){double v=editSpeed;return Double.isNaN(v)?normal:v;}
 static long frameTime;
 static final AtomicBoolean decoding=new AtomicBoolean();
 static void preview(byte[] bytes){
  if(!monitorOpen||app==null||!active||bytes==null||bytes.length>4000000||SystemClock.elapsedRealtime()-frameTime<400||!decoding.compareAndSet(false,true))return;
  frameTime=SystemClock.elapsedRealtime();
  try{
   BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
   BitmapFactory.decodeByteArray(bytes,0,bytes.length,o);
   int edge=Math.max(o.outWidth,o.outHeight);
   if(edge<1||edge>8192)return;
   o.inSampleSize=1;while(edge/o.inSampleSize>640)o.inSampleSize*=2;
   o.inJustDecodeBounds=false;
   Bitmap thumb=BitmapFactory.decodeByteArray(bytes,0,bytes.length,o);
   if(active&&thumb!=null)frame=thumb;
  }catch(RuntimeException|OutOfMemoryError ignored){}finally{decoding.set(false);}
 }
 static boolean allowStart(){
  if(LabShared.working.get()){note("Wait for model verification to finish.");return false;}
  if(LabEdit.running){note("Finish refinement before starting a graph.");return false;}
  if(app!=null&&low()){
   trim(); note("Android reports low RAM. Close other apps and retry.");return false;
  }
  return true;
 }
 static void trim(){
  previous=null;frame=null;
  if(!active){recent=null;BackendIdle.INSTANCE.pressure();}
 }
 static boolean watching;
 static void watch(){
  if(watching)return;
  watching=true;
  app.registerComponentCallbacks(new ComponentCallbacks2(){
   public void onConfigurationChanged(android.content.res.Configuration config){}
   public void onLowMemory(){trim();}
   public void onTrimMemory(int level){
    if((level>=10&&level<20)||level>=40||low())trim();
   }
  });
 }
 static boolean low(){
  ActivityManager.MemoryInfo info=new ActivityManager.MemoryInfo();
  app.getSystemService(ActivityManager.class).getMemoryInfo(info);
  return info.lowMemory||info.availMem<info.threshold;
 }
 static long grace(){
  if(app==null)return 60000;
  return low()?1000:prefs().getInt("grace",60)*1000L;
 }
 static void busy(boolean on){
  if(app==null||active==on)return;
  active=on;frame=null;
  if(!on&&low())main.post(()->{previous=null;BackendIdle.INSTANCE.pressure();});
 }
 static String route(){
  BackendProcess.Launched l=BackendProcess.INSTANCE.getLaunched();
  return l==null?"No active model":l.getModelId()+" • "+l.getWhere();
 }
 static void hardware(Lab lab,StudioEngine e){
  if(!editable(e))return;
  Activity a=lab.getActivity();
  LinearLayout l=lab.column();ScrollView scroll=new ScrollView(a);scroll.addView(l);
  DitRoute r=DitRoute.INSTANCE;r.load(app);
  ModelSpec m=ModelCatalog.INSTANCE.byId("moss_image");
  List<RunOn> options=new ArrayList<>();List<String> rejected=new ArrayList<>();
  if(m!=null)for(RunOn mode:r.rows(m)){
   DitRoute.No problem=r.whyNot(m,mode,DeviceProbe.INSTANCE.caps());
   if(problem==null)options.add(mode);else rejected.add(mode+" • "+problem);
  }
  lab.label(l,android.os.Build.SOC_MODEL+"\n"+route()+"\n\nMOSS processor preference");
  Spinner processor=new Spinner(a);
  processor.setAdapter(new ArrayAdapter<>(a,android.R.layout.simple_spinner_dropdown_item,options));
  RunOn before=r.choice("moss_image");
  processor.setSelection(Math.max(0,options.indexOf(before)));l.addView(processor);
  lab.label(l,"Changing processors unloads the idle model. Run the graph again to check the actual route."+(rejected.isEmpty()?"":"\n"+android.text.TextUtils.join("\n",rejected)));
  lab.label(l,"MOSS engine profile");
  Spinner profile=new Spinner(a);profile.setAdapter(new ArrayAdapter<>(a,android.R.layout.simple_spinner_dropdown_item,new String[]{"Original","Balanced","Draft • experimental"}));
  int oldMode=LabMoss.mode();profile.setSelection(oldMode);l.addView(profile);
  lab.label(l,"Balanced keeps full resolution and requests previews every second step. Draft requests a lower-resolution first Euler step and can change detail. Use Original for comparison.");
  if(LabPolicy.v75(android.os.Build.SOC_MODEL)&&options.contains(RunOn.NPU_INT8)){
   Button fast=new Button(a);fast.setText("Select Snapdragon INT8");
   fast.setOnClickListener(v->{processor.setSelection(options.indexOf(RunOn.NPU_INT8));profile.setSelection(1);});l.addView(fast);
   lab.label(l,"INT8 may change detail. The engine checks compatibility at launch. Compare against Auto with the same seed.");
  }
  int[] times={5,60,180,300};
  lab.label(l,"Keep idle model after leaving Studio");
  Spinner cache=new Spinner(a);cache.setAdapter(new ArrayAdapter<>(a,android.R.layout.simple_spinner_dropdown_item,new String[]{"5 seconds","1 minute","3 minutes","5 minutes"}));
  for(int i=0;i<times.length;i++)if(times[i]==prefs().getInt("grace",60))cache.setSelection(i);
  l.addView(cache);
  CheckBox live=new CheckBox(a);live.setText("Live frames in Render monitor");live.setChecked(Prefs.INSTANCE.getDitLivePreview());l.addView(live);
  lab.label(l,"Android may reclaim memory sooner. A backend must provide preview frames. Keep Studio open during a render. Temperature is monitored. Studio does not stop a hot render automatically.");
  new AlertDialog.Builder(a).setTitle("Performance").setView(scroll).setNegativeButton("Cancel",null)
  .setPositiveButton("Apply",(d,i)->{
   if(!editable(e))return;
   RunOn chosen=(RunOn)processor.getSelectedItem();
   int newMode=profile.getSelectedItemPosition();
   prefs().edit().putInt("mossProfile",newMode).apply();
   if(chosen!=null&&chosen!=before)r.set(app,"moss_image",chosen);
   if((chosen!=null&&chosen!=before)||newMode!=oldMode){LabMoss.summary="Waiting for engine restart";e.release(false);}
   Prefs.INSTANCE.setDitLivePreview(app,live.isChecked());
   prefs().edit().putInt("grace",times[cache.getSelectedItemPosition()]).apply();
  }).show();
 }
}

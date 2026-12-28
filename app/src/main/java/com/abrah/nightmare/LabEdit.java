package com.abrah.nightmare;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static com.abrah.nightmare.Lab.*;
import static com.abrah.nightmare.LabTiles.*;
import kotlin.Unit;
import kotlinx.coroutines.BuildersKt;

final class LabEdit {
 static volatile boolean running;
 static final String LOCK="lab-refinement";
 static final ExecutorService worker=Executors.newSingleThreadExecutor();
 final Activity a;
 final Lab host;
 final Bitmap source;
 final StudioGraph graph;
 final StudioPlan plan;
 final Brush brush;
 final SeekBar denoise,feather;
 final Spinner size,tile;
 final EditText prompt;
 final TextView log;
 volatile boolean stop;
 boolean working,detecting;
 final AlertDialog dialog;
 java.util.function.Consumer<String> observer;
 java.util.function.BooleanSupplier cancelled;
 boolean requireMask;
 Runnable beforeTile;
 // Headless worker for the graph. Same tiled inference and overlap blending as the brush tool.
 LabEdit(Bitmap src,StudioPlan p,java.util.function.Consumer<String> onStatus,java.util.function.BooleanSupplier stopJob){
  source=src;plan=p;observer=onStatus;cancelled=stopJob;
  host=null;a=null;graph=null;brush=null;denoise=feather=null;size=tile=null;prompt=null;log=null;dialog=null;
 }
 LabEdit(Lab lab,Bitmap src,StudioGraph g){
  host=lab;a=lab.getActivity();source=src;graph=g;plan=g.compile();
  LinearLayout l=lab.column();ScrollView s=new ScrollView(a);s.addView(l);
  lab.label(l,"Paint the area to redraw or leave blank for the whole image. Use a close crop for small details.");
  brush=new Brush(a,src);l.addView(brush,-1,Math.min(px(300),a.getResources().getDisplayMetrics().heightPixels/3));
  LinearLayout buttons=new LinearLayout(a);l.addView(buttons);
  Button erase=new Button(a);erase.setText("Erase");erase.setOnClickListener(v->{brush.erase=!brush.erase;erase.setText(brush.erase?"Paint":"Erase");});buttons.addView(erase);
  Button clear=new Button(a);clear.setText("Clear");clear.setOnClickListener(v->{brush.mask.eraseColor(Color.TRANSPARENT);brush.invalidate();});buttons.addView(clear);
  Button detail=new Button(a);detail.setText("Detail");buttons.addView(detail);
  LinearLayout detect=new LinearLayout(a);l.addView(detect);
  for(boolean hand:new boolean[]{false,true}){
   Button btn=new Button(a);btn.setText(hand?"Find hands":"Find faces");btn.setOnClickListener(v->LabDetect.find(this,hand));
   detect.addView(btn,new LinearLayout.LayoutParams(0,-2,1));
  }
  slider(l,"Brush radius",70,18,1).setOnSeekBarChangeListener(new Change(v->brush.radius=px(v)));
  lab.label(l,"Refinement prompt");
  prompt=new EditText(a);prompt.setMaxLines(3);prompt.setText(plan.getPositive());l.addView(prompt);
  denoise=slider(l,"Denoise %",90,30,5);
  feather=slider(l,"Feather • mask pixels",28,5,0);
  size=select(l,"Scale","Original","1.5×","2×","Detail • selected face or hand");
  tile=select(l,"Diffusion tile","768 px","512 px","1024 px");
  detail.setOnClickListener(v->{size.setSelection(3);denoise.setProgress(35);note("Paint over a face or hand. The selected crop will be refined at higher detail.");});
  log=new TextView(a);log.setText("Uses the loaded MOSS model and graph settings. Output goes to Pictures/PocketGraphStudio. Original stays intact.");l.addView(log);
  AlertDialog d=new AlertDialog.Builder(a).setTitle("Refine • MOSS").setView(s).setNegativeButton("Close",null).setPositiveButton("Refine",null).show();
  dialog=d;
  d.getButton(-1).setOnClickListener(v->{
   if(detecting){note("Wait for detection to finish.");return;}
   if(working){stop=true;log.setText("Stopping after this tile…");return;}
   if(running||!isReady())return;
   String text=prompt.getText().toString().trim();
   if(text.isEmpty()){prompt.setError("Enter a prompt");return;}
   if(plan.getSubtraction()!=0){note("Remove Negative Subtract for refinement. The normal negative prompt is supported.");return;}
   int mode=size.getSelectedItemPosition(),edge=new int[]{768,512,1024}[tile.getSelectedItemPosition()];
   Bitmap frozen=brush.mask.copy(Bitmap.Config.ARGB_8888,false);
   if(!RunLock.INSTANCE.tryAcquire(LOCK,false)){note("The engine is busy.");return;}
   int featherPx=feather.getProgress();double strength=denoise.getProgress()/100.;
   working=running=true;stop=false;d.setCancelable(false);d.getButton(-2).setEnabled(false);d.getButton(-1).setText("Stop");
   BackendIdle.INSTANCE.begin();LabRuntime.busy(true);
   worker.execute(()->{
    long start=SystemClock.elapsedRealtime();
    try{
     check();
     LabRuntime.editSpeed=plan.getSpeed();
     Bitmap result=process(frozen,text,mode,edge,featherPx,strength);
     check();save(result);
     long ms=SystemClock.elapsedRealtime()-start;
     Lab.record(graph,result,ms);
     message("Saved in Pictures/PocketGraphStudio • "+result.getWidth()+" × "+result.getHeight()+" • "+ms/1000.0+" s");
     note("Saved refinement in Pictures/PocketGraphStudio");
    }catch(Exception|OutOfMemoryError failure){
     String msg=failure instanceof OutOfMemoryError?"Low memory. Use 512 px tiles.":failure.getMessage();
     message("Stopped • "+msg);note("Refinement stopped • "+msg);
    }finally{
     LabRuntime.editSpeed=Double.NaN;RunLock.INSTANCE.release(LOCK);BackendIdle.INSTANCE.end();LabRuntime.busy(false);
     running=false;
     main.post(()->{working=false;if(d.isShowing()){d.setCancelable(true);d.getButton(-1).setText("Refine");d.getButton(-2).setEnabled(true);}});
    }
   });
  });
 }
 static boolean isReady(){
  if(!LabRuntime.allowStart())return false;
  BackendProcess.Launched state=BackendProcess.INSTANCE.getLaunched();
  if(state==null||!"moss_image".equals(state.getModelId())){note("Run a MOSS graph once to load the model, then reopen Refine.");return false;}
  if(BackendProcess.INSTANCE.getLaunchedHexAnima()){note("This external NPU route supports text only. Use a compatible GPU or CPU route and rerun the graph.");return false;}
  if(Prefs.INSTANCE.getContentFilter()){note("This separate refinement path is unavailable with the active content filter.");return false;}
  return true;
 }
 static void choose(Lab lab){
  new AlertDialog.Builder(lab.getActivity()).setTitle("Source for refinement").setItems(new String[]{"Last Studio render","Choose a photo…"},(d,i)->{
   if(!isReady())return;
   if(i==0)load(lab,null);else lab.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE),52);
  }).setNegativeButton("Cancel",null).show();
 }
 static void load(Lab lab,Uri uri){
  worker.execute(()->{
   try{
    ImageDecoder.Source data=uri==null?ImageDecoder.createSource(new File(app.getFilesDir(),"last.png")):ImageDecoder.createSource(app.getContentResolver(),uri);
    Bitmap b=ImageDecoder.decodeBitmap(data,(decoder,info,source)->{
     int w=info.getSize().getWidth(),h=info.getSize().getHeight();
     decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
     double ratio=Math.min(1,2048./Math.max(w,h));decoder.setTargetSize(Math.max(1,(int)(w*ratio)),Math.max(1,(int)(h*ratio)));
    });
    main.post(()->{
     StudioEngine e=current.get();if(e==null||!lab.isAdded()||!editable(e))return;
     try{new LabEdit(lab,b,e.getGraph());}catch(Exception|OutOfMemoryError err){note("Can't open refinement. "+err.getMessage());}
    });
   }catch(Exception|OutOfMemoryError err){note("Could not load photo. Try a smaller PNG or JPEG.");}
  });
 }
 static class Change implements SeekBar.OnSeekBarChangeListener {
  final java.util.function.IntConsumer listener;
  Change(java.util.function.IntConsumer l){listener=l;}
  public void onStartTrackingTouch(SeekBar b){} public void onStopTrackingTouch(SeekBar b){}
  public void onProgressChanged(SeekBar b,int v,boolean user){listener.accept(v);}
 }
 SeekBar slider(LinearLayout l,String name,int max,int start,int min){
  TextView t=new TextView(a);t.setText(name+"   "+start);l.addView(t);
  SeekBar b=new SeekBar(a);b.setMax(max);b.setMin(min);b.setProgress(start);b.setOnSeekBarChangeListener(new Change(v->t.setText(name+"   "+v)));l.addView(b);return b;
 }
 Spinner select(LinearLayout l,String title,String... names){
  host.label(l,title);Spinner s=new Spinner(a);s.setAdapter(new ArrayAdapter<>(a,android.R.layout.simple_spinner_dropdown_item,names));l.addView(s);return s;
 }
 static class Brush extends View {
  Bitmap image,mask;boolean erase;float radius=px(18),lastX,lastY;
  RectF rect=new RectF();Paint p=new Paint(3);
  Brush(Context c,Bitmap image){
   super(c);this.image=image;
   double r=Math.min(1,768./Math.max(image.getWidth(),image.getHeight()));
   mask=Bitmap.createBitmap(Math.max(1,(int)(image.getWidth()*r)),Math.max(1,(int)(image.getHeight()*r)),Bitmap.Config.ARGB_8888);
  }
  protected void onDraw(Canvas c){
   float r=Math.min((float)getWidth()/image.getWidth(),(float)getHeight()/image.getHeight());
   float w=image.getWidth()*r,h=image.getHeight()*r;
   rect.set((getWidth()-w)/2,(getHeight()-h)/2,(getWidth()+w)/2,(getHeight()+h)/2);
   c.drawColor(Color.BLACK);p.setAlpha(255);c.drawBitmap(image,null,rect,p);p.setAlpha(120);c.drawBitmap(mask,null,rect,p);
  }
  public boolean onTouchEvent(MotionEvent m){
   if(workingOrEmpty())return true;
   float k=mask.getWidth()/rect.width(),x=(m.getX()-rect.left)*k,y=(m.getY()-rect.top)*mask.getHeight()/rect.height();
   if(m.getAction()==0){getParent().requestDisallowInterceptTouchEvent(true);lastX=x;lastY=y;}
   Paint paint=new Paint(1);paint.setColor(0xff32e3ec);paint.setStrokeWidth(2*radius*k);paint.setStrokeCap(Paint.Cap.ROUND);
   if(erase)paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
   Canvas c=new Canvas(mask);c.drawLine(lastX,lastY,x,y,paint);c.drawCircle(x,y,radius*k,paint);
   lastX=x;lastY=y;invalidate();return true;
  }
  boolean workingOrEmpty(){return running||rect.isEmpty();}
 }
 void message(String s){if(observer!=null){observer.accept(s);return;}main.post(()->log.setText(s));}
 void check()throws IOException{
  if(stop||(cancelled!=null&&cancelled.getAsBoolean()))throw new IOException("Cancelled");
  if(LabRuntime.low())throw new IOException("Low RAM. Try smaller tiles.");
 }
 static byte[] png(Bitmap b)throws IOException{
  ByteArrayOutputStream out=new ByteArrayOutputStream();
  if(!b.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("PNG encoding failed");
  return out.toByteArray();
 }
 Bitmap diffuse(Bitmap input,Bitmap mask,String text,double amount,int seed,String progress)throws Exception{
  StudioMetrics metrics=StudioMetrics.Companion.getCurrent();
  long begin=SystemClock.elapsedRealtime();
  byte[] data=png(input),stencil=mask==null?null:png(mask);
  if(metrics!=null){metrics.elapsed("TILE_INPUT",begin);metrics.setEditTiles(metrics.getEditTiles()+1);}
  begin=SystemClock.elapsedRealtime();
  Object r=BuildersKt.runBlocking(kotlin.coroutines.EmptyCoroutineContext.INSTANCE,(scope,continuation)->
   Ops.INSTANCE.generate(text,plan.getNegative(),plan.getSteps(),plan.getCfg(),seed,input.getWidth(),input.getHeight(),data,amount,stencil,Collections.emptyList(),plan.getAdapters(),false,0,plan.getScheduler(),
    p->{message(progress+"  •  Step "+p.getStep()+" / "+p.getTotal());return Unit.INSTANCE;},continuation));
  if(r instanceof Ops.Result.Err){
   String reason=String.valueOf(((Ops.Result.Err)r).getBody());throw new IOException(reason.substring(0,Math.min(180,reason.length())));
  }
  if(metrics!=null)metrics.elapsed("TILE_MODEL",begin);
  begin=SystemClock.elapsedRealtime();
  byte[] bytes=((Ops.Decoded)((Ops.Result.Ok)r).getValue()).getPng();
  Bitmap output=BitmapFactory.decodeByteArray(bytes,0,bytes.length);
  if(output==null||output.getWidth()!=input.getWidth()||output.getHeight()!=input.getHeight())throw new IOException("Backend returned unexpected image dimensions");
  if(metrics!=null)metrics.elapsed("TILE_OUTPUT",begin);
  return output;
 }
 static Rect extent(Bitmap mask){
  Rect r=new Rect();int[] line=new int[mask.getWidth()];
  for(int y=0;y<mask.getHeight();y++){
   mask.getPixels(line,0,line.length,0,y,line.length,1);
   for(int x=0;x<line.length;x++)if((line[x]>>>24)>16)r.union(x,y,x+1,y+1);
  }
  return r;
 }
 static Bitmap sample(Bitmap b,RectF region,int w,int h,boolean mask){
  Bitmap out=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
  sampleInto(b,region,out,mask);
  return out;
 }
 static void sampleInto(Bitmap b,RectF region,Bitmap out,boolean mask){
  int w=out.getWidth(),h=out.getHeight();
  Canvas c=new Canvas(out);c.drawColor(Color.BLACK);
  Paint p=new Paint(2);if(mask)p.setColorFilter(new PorterDuffColorFilter(Color.WHITE,PorterDuff.Mode.SRC_IN));
  Matrix matrix=new Matrix();matrix.setRectToRect(region,new RectF(0,0,w,h),Matrix.ScaleToFit.FILL);
  c.drawBitmap(b,matrix,p);
 }
 Bitmap process(Bitmap raw,String text,int mode,int edge,int blur,double strength)throws Exception{
  check();
  int sw=source.getWidth(),sh=source.getHeight(),mw=raw.getWidth(),mh=raw.getHeight();
  Rect area=extent(raw);boolean masked=!area.isEmpty(),detail=mode==3;
  if(!masked && requireMask)throw new IOException("Paint a mask before rendering.");
  if(!masked&&detail)throw new IOException("Paint over the detail first.");
  Bitmap mask=raw;
  if(masked&&blur>0){
   Paint p=new Paint();p.setMaskFilter(new BlurMaskFilter(blur,BlurMaskFilter.Blur.NORMAL));
   int[] offset=new int[2];Bitmap alpha=raw.extractAlpha(p,offset);
   mask=Bitmap.createBitmap(mw,mh,Bitmap.Config.ARGB_8888);new Canvas(mask).drawBitmap(alpha,offset[0],offset[1],null);alpha.recycle();
  }
  int seed=plan.getSeed();if(seed==0)seed=new Random().nextInt(Integer.MAX_VALUE-1)+1;
  if(detail){
   int side=Math.min(Math.min(sw,sh),Math.max(64,(int)Math.ceil(Math.max(area.width()*sw/(double)mw,area.height()*sh/(double)mh)*1.6)));
   if(area.width()*sw/(double)mw>side||area.height()*sh/(double)mh>side)throw new IOException("Select a smaller area, or choose Original scale.");
   int x=Math.max(0,Math.min(sw-side,Math.round(area.exactCenterX()*sw/mw)-side/2));
   int y=Math.max(0,Math.min(sh-side,Math.round(area.exactCenterY()*sh/mh)-side/2));
   RectF crop=new RectF(x,y,x+side,y+side);
   Bitmap input=sample(source,crop,edge,edge,false);
   Bitmap matte=sample(mask,new RectF(x*mw/(float)sw,y*mh/(float)sh,(x+side)*mw/(float)sw,(y+side)*mh/(float)sh),edge,edge,true);
   Bitmap detailImage=diffuse(input,matte,text,strength,seed,"Detail");
   Bitmap result=source.copy(Bitmap.Config.ARGB_8888,true);
   Bitmap patch=Bitmap.createScaledBitmap(detailImage,side,side,true);
   Bitmap opacity=Bitmap.createScaledBitmap(matte,side,side,true);
   LabBlend.merge(result,patch,opacity,x,y,0,0);
   return result;
  }
  double scale=mode==1?1.5:mode==2?2:1;
  int w=(int)Math.round(sw*scale),h=(int)Math.round(sh*scale);
  if((long)w*h>9437184)throw new IOException("Use 1.5× or lower for this source. Output limit is 9 megapixels.");
  Bitmap out=sample(source,new RectF(0,0,sw,sh),w,h,false);
  int tw=Math.min(edge,round64(w)),th=Math.min(edge,round64(h));
  if(tw<edge&&tw<w&&w-tw<32)tw+=64;
  if(th<edge&&th<h&&h-th<32)th+=64;
  int[] xs=axis(w,tw),ys=axis(h,th);
  int count=0;
  // A tile finishes encoding, inference and blending before we repaint either
  // scratch bitmap. Both buffers are completely filled by sampleInto.
  Bitmap input=null,matte=null;
  boolean complete=false;
  try{
   if(masked)matte=Bitmap.createBitmap(tw,th,Bitmap.Config.ARGB_8888);
   for(int j=0;j<ys.length;j++)for(int i=0;i<xs.length;i++){
    check();int x=xs[i],y=ys[j],rw=Math.min(w,tw),rh=Math.min(h,th);
    String status="Tile "+(++count)+" / "+(xs.length*ys.length);
    RectF region=new RectF((float)x/w,(float)y/h,(float)(x+rw)/w,(float)(y+rh)/h);
    if(matte!=null){
     sampleInto(mask,new RectF(region.left*mw,region.top*mh,region.right*mw,region.bottom*mh),matte,true);
     if(!hasWhite(matte)){
      StudioMetrics metrics=StudioMetrics.Companion.getCurrent();
      if(metrics!=null)metrics.setSkippedTiles(metrics.getSkippedTiles()+1);
      continue;
     }
    }
    if(beforeTile!=null){beforeTile.run();check();}
    if(input==null)input=Bitmap.createBitmap(tw,th,Bitmap.Config.ARGB_8888);
    sampleInto(source,new RectF(region.left*sw,region.top*sh,region.right*sw,region.bottom*sh),input,false);
    long start=SystemClock.elapsedRealtime();message(status);
    Bitmap result=diffuse(input,matte,text,strength,seed,status),patch=null,opacity=null;
    try{
     check();
     patch=Bitmap.createScaledBitmap(result,rw,rh,true);
     opacity=matte==null?null:Bitmap.createScaledBitmap(matte,rw,rh,true);
     LabBlend.merge(out,patch,opacity,x,y,i==0?0:xs[i-1]+tw-x,j==0?0:ys[j-1]+th-y);
    }finally{
     if(patch!=null && patch!=result)patch.recycle();
     result.recycle();
     if(opacity!=null && opacity!=matte)opacity.recycle();
    }
    message(status+" • "+(SystemClock.elapsedRealtime()-start)/1000.+" s");
   }
   complete=true;
   return out;
  }finally{
   if(!complete)out.recycle();
   if(input!=null)input.recycle();
   if(matte!=null)matte.recycle();
   if(mask!=raw)mask.recycle();
  }
 }
 static boolean hasWhite(Bitmap m){
  int[] line=new int[m.getWidth()];
  for(int y=0;y<m.getHeight();y++){
   m.getPixels(line,0,line.length,0,y,line.length,1);
   for(int pixel:line)if((pixel&255)!=0)return true;
  }
  return false;
 }
 static void save(Bitmap b)throws IOException{
  ContentResolver r=app.getContentResolver();ContentValues v=new ContentValues();
  v.put("_display_name","Studio-Edit-"+stamp()+".png");v.put("mime_type","image/png");v.put("relative_path","Pictures/PocketGraphStudio");v.put("is_pending",1);
  Uri u=r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,v);
  if(u==null)throw new IOException("Cannot create output");
  try{
   try(OutputStream stream=r.openOutputStream(u)){if(stream==null||!b.compress(Bitmap.CompressFormat.PNG,100,stream))throw new IOException("Could not write image");}
   v.clear();v.put("is_pending",0);if(r.update(u,v,null,null)!=1)throw new IOException("Could not publish to Pictures");
  }catch(Exception ex){r.delete(u,null,null);throw ex;}
 }
}

package com.abrah.nightmare;

import android.app.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import android.graphics.*;
import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.*;
import java.util.*;
import java.lang.ref.WeakReference;
import java.util.concurrent.*;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;

public class Lab extends Fragment {
 static WeakReference<StudioEngine> current=new WeakReference<>(null);
 static Context app;
 static final ExecutorService io=Executors.newSingleThreadExecutor();
 static final Handler main=new Handler(Looper.getMainLooper());
 static volatile String last="No renders yet";
 static final List<StudioNode> clip=new ArrayList<>();
 static final String tag="StudioTools";
 static Bitmap previous, recent;
 static int px(int n){return Math.round(app.getResources().getDisplayMetrics().density*n);}
 static void note(String text){main.post(()->Toast.makeText(app,text,Toast.LENGTH_LONG).show());}
 public static void bind(StudioEngine e){if(current.get()!=e) current=new WeakReference<>(e);}
 public static void attach(Activity a){
  app=a.getApplicationContext();LabRuntime.watch();
  if(a.getFragmentManager().findFragmentByTag(tag)==null)
   a.getFragmentManager().beginTransaction().add(new Lab(),tag).commitNow();
 }
 public static void open(Activity a,StudioEngine engine) {
  bind(engine);
  Lab lab=(Lab)a.getFragmentManager().findFragmentByTag(tag);
  if(lab!=null&&lab.isAdded()&&!a.isFinishing()&&!a.isDestroyed())lab.menu();
 }
 static SharedPreferences prefs(){return app.getSharedPreferences(tag,0);}
 static String stamp(){return new SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.US).format(new Date());}
 static String folder(){return prefs().getString("tree",null);}
 static void write(String tree,String name,String json)throws Exception{
  Uri t=Uri.parse(tree);
  ContentResolver r=app.getContentResolver();
  Uri dir=DocumentsContract.buildDocumentUriUsingTree(t,DocumentsContract.getTreeDocumentId(t));
  Uri f=DocumentsContract.createDocument(r,dir,"application/json",name.replaceAll("[^a-zA-Z0-9._ -]","_")+"-"+stamp()+".json");
  if(f==null)throw new IOException();
  try(OutputStream out=r.openOutputStream(f,"wt")){out.write(json.getBytes(StandardCharsets.UTF_8));}
  catch(Exception ex){try{DocumentsContract.deleteDocument(r,f);}catch(Exception ignore){}throw ex;}
 }
 public static void backup(String name, StudioGraph graph){
  if(app==null||folder()==null)return;
  String tree=folder();
  io.execute(()->{try{write(tree,name,graph.json());note("Backup saved • "+name);}
   catch(Exception e){note("Backup failed. Check the folder and available space.");}});
 }
 void choose(){
  Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
  i.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION);
  i.putExtra(DocumentsContract.EXTRA_INITIAL_URI,DocumentsContract.buildDocumentUri("com.android.externalstorage.documents","primary:Documents"));
  startActivityForResult(i,51);
 }
 public void onActivityResult(int code,int result,Intent data){
  if(code==52&&result==Activity.RESULT_OK&&data!=null&&data.getData()!=null){LabEdit.load(this,data.getData());return;}
  if(code!=51||result!=Activity.RESULT_OK||data==null||data.getData()==null)return;
  Uri t=data.getData();
  try{
   if(t.toString().equals(LabShared.settings(app).getString(LabShared.TREE,null)))throw new IOException();
   app.getContentResolver().takePersistableUriPermission(t,data.getFlags()&3);
   prefs().edit().putString("tree",t.toString()).apply();
   StudioEngine e=current.get();if(e!=null)backup("Workflow",e.getGraph());
  }catch(Exception x){note("Choose a writable folder in Documents.");}
 }
 static File history(){return new File(app.getFilesDir(),"lab-history");}
 static File[] entries(){
  File[] f=history().listFiles((d,n)->n.endsWith(".json"));if(f==null)return new File[0];
  Arrays.sort(f,Collections.reverseOrder());return f;
 }
 /** @return the history entry name, or null when nothing was recorded. */
 public static String record(StudioGraph g,Bitmap b,long ms){
  if(app==null)return null;
  final Bitmap thumb;
  try{
   last=String.format(Locale.US,"%d × %d  •  %.1f s incl. save",b.getWidth(),b.getHeight(),ms/1000.);
   float scale=Math.min(1,768f/Math.max(b.getWidth(),b.getHeight()));
   thumb=Bitmap.createBitmap(Math.max(1,Math.round(b.getWidth()*scale)),Math.max(1,Math.round(b.getHeight()*scale)),Bitmap.Config.ARGB_8888);
   new Canvas(thumb).drawBitmap(b,null,new Rect(0,0,thumb.getWidth(),thumb.getHeight()),new Paint(Paint.FILTER_BITMAP_FLAG));
   main.post(()->{previous=recent;recent=thumb;});
  }catch(RuntimeException|OutOfMemoryError ignored){return null;}
  String name=stamp();
  io.execute(()->{try{
   history().mkdirs();
   try(FileOutputStream dst=new FileOutputStream(new File(history(),name+".jpg"))){ thumb.compress(Bitmap.CompressFormat.JPEG,92,dst); }
   File tmp=new File(history(),name+".tmp");
   Files.write(tmp.toPath(),g.json().getBytes(StandardCharsets.UTF_8));
   Files.move(tmp.toPath(),new File(history(),name+".json").toPath());
   File[] files=entries();int regular=0;
   for(File old:files) {
    if(prefs().getBoolean("star-"+old.getName(),false)||++regular<=40)continue;
    new File(history(),old.getName().replace(".json",".jpg")).delete();
    if(old.delete())prefs().edit().remove("original-"+old.getName().replace(".json","")).apply();
   }
  }catch(Exception ex){note("Render saved, but history could not be written.");}});
  return name;
 }
 /** Shows a new image title in History. Runs after any pending record. */
 public static void retitle(String entry,String title){
  if(app==null||entry==null||entry.isEmpty())return;
  io.execute(()->{try{
   File f=new File(history(),entry+".json");if(!f.isFile())return;long when=f.lastModified();
   StudioGraph g=StudioGraph.Companion.read(new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8));
   File tmp=new File(history(),entry+".tmp");
   Files.write(tmp.toPath(),g.titled(title).json().getBytes(StandardCharsets.UTF_8));
   Files.move(tmp.toPath(),f.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);f.setLastModified(when);
  }catch(Exception ex){note("Image renamed. History still shows the old title.");}});
 }
 static boolean editable(StudioEngine e){
  if(LabShared.working.get()||LabEdit.running||e.getBusy()||e.getImporting()||e.getReleasing()||e.getWaiting()>0){note("Wait for the queue to finish.");return false;}return true;
 }
 void presets(StudioEngine e){
  String[] names={"768 × 768   •   Draft","896 × 896   •   Balanced","1024 × 1024   •   Detail","768 × 1024   •   Portrait","1024 × 768   •   Landscape"};
  int[] w={768,896,1024,768,1024},h={768,896,1024,1024,768};
  new AlertDialog.Builder(getActivity()).setTitle("MOSS • 4 steps / CFG 1.25 / Euler").setItems(names,(d,i)->{
   if(!editable(e))return;
   try{
    StudioGraph g=e.getGraph();StudioPlan plan=g.compile();
    List<StudioNode> nodes=new ArrayList<>();
    int seed=plan.getSeed()==0?new Random().nextInt(Integer.MAX_VALUE-1)+1:plan.getSeed();
    for(StudioNode n:g.getNodes()){
     Map<String,String> p=new LinkedHashMap<>(n.getParams());
     if(n.getKind()==StudioType.LATENT){p.put("width",""+w[i]);p.put("height",""+h[i]);}
     else if(n.getKind()==StudioType.SAMPLE){
      p.put("seed",""+seed);p.put("after","fixed");p.put("batch","1");p.put("steps","4");p.put("cfg","1.25");p.put("sampler","euler");p.put("scheduler","normal");
     }else if(n.getKind()==StudioType.LORA&&PocketComfy.SPEED.equals(n.value("lora")))p.put("strength","1.0");
     nodes.add(new StudioNode(n.getId(),n.getKind(),n.getX(),n.getY(),p,n.getIns(),n.getWidth(),n.getExtra(),n.getCollapsed()));
    }
    StudioGraph next=new StudioGraph(nodes);
    if(next.compile().getSpeed()!=1.0){note("Enable the stock four-step SFT LoRA.");return;}
    e.change(next,true);note("Fixed seed "+seed+" • Batch 1 • Undo to revert");
   }catch(Exception ex){note("Check graph links and parameters. "+ex.getMessage());}
  }).setNegativeButton("Cancel",null).show();
 }
 void menu(){
  StudioEngine e=current.get();if(e==null){note("Open the graph first.");return;}
  String[] labels={"MOSS quality presets","Refine image / paint mask","Performance & processor","Prompt emphasis…","Sampling, batch & LoRA","Copy nodes…","Paste nodes ("+clip.size()+")","Duplicate nodes…",
    "Render history","Compare last two renders","Render monitor • live preview","PNG workflow metadata  •  "+(e.getEmbed()?"on":"off"),
    folder()==null?"Choose backup folder…":"Back up current graph now","Backup settings","Release idle model"};
  new AlertDialog.Builder(getActivity()).setTitle("Studio tools").setItems(labels,(d,i)->{
   if(i==0){if(editable(e))presets(e);return;}
   if(i==1){if(editable(e))LabEdit.choose(this);return;}
   if(i==2){LabRuntime.hardware(this,e);return;}
   if(i==3){LabPrompt.choose(this,e);return;} i-=4;
   if(i<5&&!editable(e))return;
   switch(i){
    case 0:tune(e);break;
    case 1:case 3:select(e,i==3);break;
    case 2:paste(e,clip);break;
    case 4:restore(e);break;
    case 5:compare();break;
    case 6:stats(e);break;
    case 7:e.toggleEmbed();break;
    case 8:if(folder()==null)choose();else backup("Workflow",e.getGraph());break;
    case 9:new AlertDialog.Builder(getActivity()).setTitle("Workflow backups")
     .setMessage((folder()==null?"Off":DocumentsContract.getTreeDocumentId(Uri.parse(folder())))+
     "\n\nCreate or select Documents/PocketGraphStudio. A dated JSON copy is written now and after every named save. Includes prompts, not model files. Use Workflow → Import JSON or PNG to restore.")
     .setPositiveButton("Choose folder",(x,y)->choose()).setNegativeButton("Cancel",null)
     .setNeutralButton("Turn off",(x,y)->{String old=folder();prefs().edit().remove("tree").apply();
     if(old!=null&&!old.equals(LabShared.settings(app).getString(LabShared.TREE,null)))try{app.getContentResolver().releasePersistableUriPermission(Uri.parse(old),3);}catch(Exception ignore){}}).show();break;
    case 10:if(editable(e))e.release(false);break;

   }
  }).setNegativeButton("Cancel",null).show();
 }
 void restore(StudioEngine e){
  File[] files=entries();if(files.length==0){note("History starts with your first saved render.");return;}
  String[] title=new String[files.length];for(int i=0;i<title.length;i++)title[i]=new SimpleDateFormat("MMM d, HH:mm:ss",Locale.getDefault()).format(new Date(files[i].lastModified()));
  new AlertDialog.Builder(getActivity()).setTitle("Restore graph • last 30").setItems(title,(d,i)->{
   if(!editable(e))return;
   try{StudioGraph g=StudioGraph.Companion.read(new String(Files.readAllBytes(files[i].toPath()),StandardCharsets.UTF_8));e.openTab(g,g.title(),g,false);}
   catch(Exception ex){note("Could not restore graph.");}
  }).setNeutralButton("Clear history",(d,i)->new AlertDialog.Builder(getActivity()).setMessage("Delete saved render settings? Images will stay.")
   .setPositiveButton("Delete",(a,b)->io.execute(()->{for(File f:files)f.delete();})).setNegativeButton("Cancel",null).show()).setNegativeButton("Cancel",null).show();
 }
 void select(StudioEngine e,boolean duplicate){
  List<StudioNode> nodes=e.getGraph().getNodes();
  boolean[] checked=new boolean[nodes.size()];String[] titles=new String[nodes.size()];
  for(int i=0;i<titles.length;i++)titles[i]="#"+nodes.get(i).getId()+"   "+nodes.get(i).getTitle();
  new AlertDialog.Builder(getActivity()).setTitle("Select nodes").setMultiChoiceItems(titles,checked,(d,i,v)->checked[i]=v)
  .setPositiveButton(duplicate?"Duplicate":"Copy",(d,i)->{
   List<StudioNode> pick=new ArrayList<>();for(int j=0;j<checked.length;j++)if(checked[j])pick.add(nodes.get(j));
   if(duplicate)paste(e,pick);else{clip.clear();clip.addAll(pick);note(clip.size()+" copied • internal links only");}
  }).setNegativeButton("Cancel",null).show();
 }
 void paste(StudioEngine e,List<StudioNode> pick){
  if(!editable(e))return;
  if(pick.isEmpty()){note("Copy at least one node first.");return;}
  if(pick.size()+e.getGraph().getNodes().size()>64){note("Up to 64 nodes per graph.");return;}
  try{e.change(new StudioGraph(LabGraph.paste(e.getGraph().getNodes(),pick)),true);e.setReset(e.getReset()+1);}
  catch(IllegalArgumentException ex){note(ex.getMessage());}
 }
 LinearLayout column(){
  LinearLayout l=new LinearLayout(getActivity());l.setOrientation(LinearLayout.VERTICAL);l.setPadding(px(20),px(12),px(20),px(12));return l;
 }
 void label(LinearLayout l,String text){
  TextView t=new TextView(getActivity());t.setText(text);t.setPadding(0,px(10),0,px(4));t.setTextSize(15);l.addView(t);
 }
 void tune(StudioEngine e){
  StudioGraph source=e.getGraph();LinearLayout l=column();ScrollView scroll=new ScrollView(getActivity());scroll.addView(l);
  Map<StudioNode,Map<String,View>> fields=new LinkedHashMap<>();
  for(StudioNode n:source.getNodes()){
   boolean sample=n.getKind()==StudioType.SAMPLE;
   if(!sample&&n.getKind()!=StudioType.LORA)continue;
   label(l,"#"+n.getId()+"   "+(sample?"Sampler":n.value("lora")));
   Map<String,View> vs=new LinkedHashMap<>();fields.put(n,vs);
   String[] keys=sample?new String[]{"sampler","scheduler","steps","cfg","batch","seed","after"}:new String[]{"strength"};
   String[] names=sample?new String[]{"Sampler","Scheduler","Steps • 1–50","CFG • 1–15","Batch • 1–5","Seed • 0 randomizes","After each image"}:new String[]{"Strength • −2 to 2"};
   for(int j=0;j<keys.length;j++){
    String k=keys[j];label(l,names[j]);List<String> options=k.equals("sampler")?StudioGraph.Companion.getSamplers():k.equals("scheduler")?StudioGraph.Companion.getSchedules():k.equals("after")?Arrays.asList("fixed","increment","decrement","randomize"):null;
    View field;
    if(options!=null){
     Spinner s=new Spinner(getActivity());s.setAdapter(new ArrayAdapter<String>(getActivity(),android.R.layout.simple_spinner_dropdown_item,options));
     s.setSelection(Math.max(0,options.indexOf(n.value(k))));field=s;
    }else{
     EditText t=new EditText(getActivity());t.setSingleLine();t.setInputType(2+((k.equals("cfg")||k.equals("strength"))?8192:0)+(k.equals("strength")?4096:0));
     t.setText(n.value(k));field=t;
    }
    l.addView(field);vs.put(k,field);
   }
  }
  if(fields.isEmpty()){note("Add a sampler or LoRA node first.");return;}
  AlertDialog dialog=new AlertDialog.Builder(getActivity()).setTitle("Generation settings").setView(scroll).setPositiveButton("Apply",null).setNegativeButton("Cancel",null).show();
  dialog.getButton(-1).setOnClickListener(v->{
   if(!editable(e)||e.getGraph()!=source){dialog.dismiss();return;}
   List<StudioNode> nodes=new ArrayList<>();
   for(StudioNode n:source.getNodes()){
    if(!fields.containsKey(n)){nodes.add(n);continue;}
    Map<String,String> params=new LinkedHashMap<>(n.getParams());
    for(Map.Entry<String,View> entry:fields.get(n).entrySet()){
     String k=entry.getKey();View f=entry.getValue();
     String value=f instanceof Spinner?((Spinner)f).getSelectedItem().toString():((EditText)f).getText().toString().trim().replace(',','.');
     if(f instanceof EditText&&!LabGraph.valid(k,value)){((EditText)f).setError("Outside the allowed range");f.requestFocus();return;}
     params.put(k,value);
    }
    nodes.add(new StudioNode(n.getId(),n.getKind(),n.getX(),n.getY(),params,n.getIns(),n.getWidth(),n.getExtra(),n.getCollapsed()));
   }
   e.change(new StudioGraph(nodes),true);dialog.dismiss();
  });
 }
 ScrollView wrap(View v){ScrollView s=new ScrollView(getActivity());s.addView(v);return s;}
 void stats(StudioEngine e){
  LinearLayout l=column();TextView t=new TextView(getActivity());t.setTextSize(16);l.addView(t);
  ImageView image=new ImageView(getActivity());image.setAdjustViewBounds(true);image.setMaxHeight(px(240));l.addView(image);
  AlertDialog dialog=new AlertDialog.Builder(getActivity()).setTitle("Render monitor").setView(wrap(l)).setPositiveButton("Close",null).show();
  Runnable update=new Runnable(){public void run(){
   if(!dialog.isShowing()||!isAdded())return;
   ActivityManager.MemoryInfo m=new ActivityManager.MemoryInfo();
   app.getSystemService(ActivityManager.class).getMemoryInfo(m);
   java.lang.Runtime r=java.lang.Runtime.getRuntime();
   t.setText(LabRuntime.route()+"\n"+LabMoss.summary+"\n"+LabMoss.timing+"\n"+"\n"+android.os.Build.SOC_MODEL+"  •  "+android.os.Build.MODEL+"\n"+e.getStatus()+"  "+Math.round(e.getFraction()*100)+"%\nQueued: "+e.getWaiting()+"\nLast: "+last+"\nAvailable RAM: "+(m.availMem>>20)+" MiB"+(m.lowMemory?" • LOW":"")+"\nJava heap: "+((r.totalMemory()-r.freeMemory())>>20)+" / "+(r.maxMemory()>>20)+" MiB\nNative heap: "+(Debug.getNativeHeapAllocatedSize()>>20)+" MiB");
   Bitmap frame=LabRuntime.frame;image.setImageBitmap(frame==null?recent:frame);main.postDelayed(this,800);
  }};
  LabRuntime.monitorOpen=true;update.run();dialog.setOnDismissListener(x->{LabRuntime.monitorOpen=false;LabRuntime.frame=null;main.removeCallbacks(update);});
 }
 void compare(){
  Bitmap a=previous,b=recent;
  if(a==null||b==null){note("Render two images during this session first.");return;}
  LinearLayout l=column();
  View canvas=new View(getActivity()){
   protected void onDraw(Canvas c){
    int split=(int)(getWidth()*getAlphaValue());
    for(Bitmap img:new Bitmap[]{a,b}){
     float s=Math.min((float)getWidth()/img.getWidth(),(float)getHeight()/img.getHeight());
     float w=img.getWidth()*s,h=img.getHeight()*s;
     c.save();if(img==b)c.clipRect(split,0,getWidth(),getHeight());
     c.drawColor(Color.BLACK);c.drawBitmap(img,null,new RectF((getWidth()-w)/2,(getHeight()-h)/2,(getWidth()+w)/2,(getHeight()+h)/2),new Paint(2));c.restore();
    }
    Paint p=new Paint();p.setColor(Color.WHITE);p.setStrokeWidth(px(2));c.drawLine(split,0,split,getHeight(),p);
   }
   float getAlphaValue(){return ((Integer)getTag())/100f;}
  };
  canvas.setTag(50);l.addView(canvas,-1,Math.min(px(350),getResources().getDisplayMetrics().heightPixels/2));
  SeekBar bar=new SeekBar(getActivity());bar.setProgress(50);l.addView(bar);
  bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onProgressChanged(SeekBar b,int i,boolean user){canvas.setTag(i);canvas.invalidate();}
   public void onStartTrackingTouch(SeekBar b){} public void onStopTrackingTouch(SeekBar b){}
  });
  new AlertDialog.Builder(getActivity()).setTitle("Previous  /  Latest").setView(l).setPositiveButton("Close",null).show();
 }
}

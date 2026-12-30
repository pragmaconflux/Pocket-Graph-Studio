package com.abrah.nightmare;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.net.*;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.system.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import kotlin.jvm.functions.Function2;
import kotlinx.coroutines.JobKt;
import org.json.*;

// Only file handles opened by Android's tree picker are used. ModelSpec.ownDir
// remains private for legacy installs. No storage path is derived from a URI.
final class LabShared {
 static final String ID="moss_image", PREF="studio_moss_share_035", TREE="tree";
 static final String[] NAMES={"dit.gguf","llm.gguf","vae.safetensors","tokenizer.json","moss_sft_4step_rank_64_lora.safetensors"};
 static final AtomicBoolean working=new AtomicBoolean();
 static volatile Session active;
 private static final ThreadLocal<Session> testing=new ThreadLocal<>();
 static SharedPreferences settings(Context c){return c.getSharedPreferences(PREF,Context.MODE_PRIVATE);}
 static File directory(String id){
  if(!ID.equals(id))return null;
  Session s=testing.get();
  if(s==null)s=active;
  return s==null?null:s.dir;
 }
 static int sharedReady(Context c){
  Session s=active;
  if(s==null)return settings(c).contains(TREE)?0:-1;
  try{s.check();return 1;}catch(Exception ex){return 0;}
 }
 static String status(){
  if(active!=null)return "Shared MOSS-S24 • read only";
  return "MOSS shared folder…";
 }
 static final class Session implements Closeable {
  final File dir;
  final String[] names;
  final boolean h3;
  final String bridge;
  final File tokenizer;
  long tokenizerBytes;
  volatile boolean direct;
  final ParcelFileDescriptor[] files=new ParcelFileDescriptor[NAMES.length];
  final String[] stamps=new String[NAMES.length];
  Session(Context c) throws IOException { this(c,new File(c.getNoBackupFilesDir(),"studio-shared/moss_image")); }
  Session(Context c,File directory) throws IOException {
   this(c,directory,NAMES);
  }
  Session(Context c,File directory,String[] names) throws IOException {
   this.names=names;
   h3=names!=NAMES;
   dir=directory;
   if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Cannot prepare shared model links.");
   tokenizer=StudioTokenizer.inModel(dir);
   bridge=new File(c.getApplicationInfo().nativeLibraryDir,"liblabmoss.so").getAbsolutePath();
  }
  File file(int i){return new File(dir,names[i]);}
  StudioFileCheck.Stamp snapshot(int i) throws Exception {
   return snapshot(i, files[i]);
  }
  StudioFileCheck.Stamp snapshot(int i, ParcelFileDescriptor handle) throws Exception {
   StructStat st=Os.fstat(handle.getFileDescriptor());
   // An open fd can outlive its directory entry, including a same-second replacement.
   if(h3 && st.st_nlink==0)throw new StudioFileCheck.Failure(
     "FastH3 file missing or replaced. Select the complete folder again.");
   if(!OsConstants.S_ISREG(st.st_mode))throw new IOException("Choose local internal storage. "+names[i]+" is not a regular file.");
   return new StudioFileCheck.Stamp(st.st_dev,st.st_ino,st.st_size,st.st_mtime,st.st_ctime);
  }
  String info(int i) throws Exception { return snapshot(i).key(); }
  void check() throws Exception {
   if(!h3 && (tokenizerBytes<=0 || !tokenizer.isFile() || !tokenizer.canRead() || tokenizer.length()!=tokenizerBytes ||
      java.nio.file.Files.isSymbolicLink(tokenizer.toPath())))
    throw new IOException("Local tokenizer is unavailable. Reopen Studio to prepare it again.");
   for(int i=0;i<NAMES.length;i++){
    if(!stamps[i].equals(info(i))||!file(i).isFile()||
       (!file(i).equals(tokenizer) && !Os.readlink(file(i).getPath()).equals("/proc/self/fd/"+files[i].getFd())))
     throw new IOException(h3?"H3 files changed. Select the folder again.":"MOSS files changed. Reopen Studio and select MOSS-S24 again.");
   }
  }
  public void close(){
   for(int i=0;i<NAMES.length;i++)if(files[i]!=null){
    try{files[i].close();}catch(IOException ignored){}
    try{if(OsConstants.S_ISLNK(Os.lstat(file(i).getPath()).st_mode))java.nio.file.Files.deleteIfExists(file(i).toPath());}catch(Exception ignored){}
   }
  }
 }
 static Map<String,Uri> documents(ContentResolver r,Uri tree)throws IOException{
  Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
  Map<String,Uri> map=new HashMap<>();
  try(Cursor rows=r.query(children,new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_DOCUMENT_ID},null,null,null)){
   if(rows==null)throw new IOException("Cannot read MOSS-S24.");
   while(rows.moveToNext()){
    String name=rows.getString(0);
    if(!Arrays.asList(NAMES).contains(name))continue;
    if(map.containsKey(name))throw new IOException("Duplicate file name: "+name);
    map.put(name,DocumentsContract.buildDocumentUriUsingTree(tree,rows.getString(1)));
   }
  }
  for(String name:NAMES)if(!map.containsKey(name))throw new IOException("Add the new file to MOSS-S24 and reselect the folder. Missing "+name);
  return map;
 }
 static JSONObject manifest(Context c)throws Exception{
  try(InputStream in=c.getAssets().open("pocket-moss.json"); ByteArrayOutputStream out=new ByteArrayOutputStream()){
   byte[] buf=new byte[4096];
   for(int n;(n=in.read(buf))!=-1;)out.write(buf,0,n);
   JSONObject data=new JSONObject(out.toString("UTF-8")),parts=new JSONObject();
   JSONArray items=data.getJSONArray("files");
   for(int i=0;i<items.length();i++){
    JSONObject obj=items.getJSONObject(i);parts.put(obj.getString("local"),obj);
   }
   return parts;
  }
 }
 interface Report { void show(String message,float part); }
 static void checkCancel(Continuation<?> job){
  if(job!=null)JobKt.ensureActive(job.getContext());
 }
 static void releaseRead(Context c,String saved,boolean owned){
  if(!owned||saved==null||saved.equals(c.getSharedPreferences("StudioTools",0).getString("tree",null)))return;
  try{c.getContentResolver().releasePersistableUriPermission(Uri.parse(saved),Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(Exception ignored){}
 }
 static void bind(Context c,Uri tree,boolean restore,Report report,Continuation<?> job)throws Exception{
  if(!working.compareAndSet(false,true))throw new IOException("Already checking a model folder.");
  Session next=null;
  boolean committed=false,acquired=false;
  ContentResolver resolver=c.getContentResolver();
  SharedPreferences prefs=settings(c);
  String stage="folder access";
  String prior=prefs.getString(TREE,null);
  boolean owned=prefs.getBoolean("ownRead",false);
  try{
   if(active!=null)throw new IOException("Shared MOSS is already active. Restart Studio before changing folders.");
   if(!DocumentsContract.isTreeUri(tree)||!"content".equals(tree.getScheme()))throw new IOException("Choose a local folder.");
   boolean hadRead=false;
   for(UriPermission perm:resolver.getPersistedUriPermissions())
    if(perm.getUri().equals(tree)&&perm.isReadPermission())hadRead=true;
   if(!hadRead){
    resolver.takePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);
    acquired=true;
   }
   Map<String,Uri> docs=documents(resolver,tree);
   JSONObject parts=manifest(c);
   long total=0,done=0;
   for(String name:NAMES)total+=parts.getJSONObject(name).getLong("bytes");
   next=new Session(c);
   SharedPreferences.Editor update=prefs.edit().putString(TREE,tree.toString());

   int refreshed=0;
   for(int i=0;i<NAMES.length;i++){
    checkCancel(job);
    String name=NAMES[i];Uri doc=docs.get(name);
    stage=name;
    prefs.edit().putString("inProgress",stage).putString("diagnostic","Checking "+stage).commit();
    JSONObject spec=parts.getJSONObject(name);
    long length=spec.getLong("bytes");
    ParcelFileDescriptor fd=resolver.openFileDescriptor(doc,"r");
    if(fd==null)throw new IOException("Cannot open "+name);
    next.files[i]=fd;
    final Session session=next;
    final int index=i;
    final ParcelFileDescriptor handle=fd;
    StudioFileCheck.Stamp start=next.snapshot(i);
    String expected=spec.getString("sha256");
    String prefix=doc.toString()+"|";
    String key=prefix+start.key()+"|"+expected;
    if(!restore||!tree.toString().equals(prior)||!key.equals(prefs.getString(name,null))||start.size!=length){
     final long base=done, amount=total;
     StudioFileCheck.Stamp verified=StudioFileCheck.verify(name,length,expected,start,retry->{
        checkCancel(job);
        Os.lseek(handle.getFileDescriptor(),0,OsConstants.SEEK_SET);
        String action=retry?"Rechecking ":"Checking ";
        report.show(action+name+"…",(float)base/amount);
        return StudioVerifier.verify(c,handle,length,off->{
            checkCancel(job);
            float fraction=(float)(base+off)/amount;
            report.show(action+name+" • "+(int)(fraction*100)+"%",fraction);
        });
     },()->session.snapshot(index));
     Os.lseek(handle.getFileDescriptor(),0,OsConstants.SEEK_SET);
     if(!verified.key().equals(start.key()))refreshed++;
     next.stamps[i]=verified.key();
     key=prefix+next.stamps[i]+"|"+expected;
    }else{
     next.stamps[i]=start.key();
    }
    if(name.equals("tokenizer.json")){
     report.show("Preparing local tokenizer…",(float)(done+length)/total);
     StudioTokenizer.prepare(next.dir,length,spec.getString("sha256"),
         () -> new ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd.getFileDescriptor())),
         offset -> checkCancel(job));
     // Cache the original document's verification key, but pass the private
     // descriptor to the bridge so its identity matches the host's lookup.
     fd.close();
     next.files[i]=ParcelFileDescriptor.open(next.tokenizer,ParcelFileDescriptor.MODE_READ_ONLY);
     next.stamps[i]=next.info(i);
     next.tokenizerBytes=length;
     update.putString(name,key);done+=length;
     continue;
    }
    String path=next.file(i).getAbsolutePath();
    try{
     if(!OsConstants.S_ISLNK(Os.lstat(path).st_mode))throw new IOException("Unexpected internal link conflict.");
     java.nio.file.Files.deleteIfExists(next.file(i).toPath());
    }catch(ErrnoException missing){if(missing.errno!=OsConstants.ENOENT)throw missing;}
    Os.symlink("/proc/self/fd/"+fd.getFd(),path);
    if(next.file(i).length()!=length)throw new IOException("Cannot reopen "+name+" in place. Use a local folder.");
    update.putString(name,key);done+=length;
   }
   checkCancel(job);
   stage="native access";
   prefs.edit().putString("inProgress",stage).putString("diagnostic","Checking "+stage).commit();
   next.check();
   report.show("Checking native access…",1f);
   java.lang.Process probe=launch(new ProcessBuilder("--check").redirectErrorStream(true),next);
   if(!probe.waitFor(4,TimeUnit.SECONDS)||probe.exitValue()!=0){probe.destroy();throw new IOException("Shared model check failed.");}
   stage="model catalog";
   prefs.edit().putString("inProgress",stage).putString("diagnostic","Checking "+stage).commit();
   testing.set(next);
   try{
    ModelSpec model=ModelCatalog.INSTANCE.byId(ID);
    if(model==null||!model.installed(c))throw new IOException("Model catalog rejected this MOSS-S24 pack.");
   }finally{testing.remove();}
   checkCancel(job);
   update.putBoolean("ownRead",acquired||(tree.toString().equals(prior)&&owned));
   if(!update.remove("inProgress").commit())throw new IOException("Cannot save the shared folder.");
   active=next;committed=true;
   if(!tree.toString().equals(prior))releaseRead(c,prior,owned);
   SelectedModel.INSTANCE.set(c,ID);
   ModelCatalog.INSTANCE.refreshInstalled(c);
   prefs.edit().putString("diagnostic",(next.direct?"Shared pack verified via Android handles + model-directory tokenizer":"Shared pack verified via links + model-directory tokenizer")+" · refreshed timestamps "+refreshed).apply();
   report.show("Shared MOSS-S24 ready",1f);
  }catch(java.util.concurrent.CancellationException cancelled){
   throw cancelled;
  }catch(Exception|LinkageError|OutOfMemoryError problem){
   String detail=problem instanceof BridgeFailure || problem instanceof StudioFileCheck.Failure ? " "+problem.getMessage() : "";
   prefs.edit().putString("diagnostic","Stopped at "+stage+" "+problem.getClass().getSimpleName()+detail).apply();
   throw new IOException("Stopped at "+stage+" ("+problem.getClass().getSimpleName()+"). "+problem.getMessage(),problem);
  }finally{
   prefs.edit().remove("inProgress").commit();
   if(!committed){
    if(next!=null)next.close();
    if(acquired)try{resolver.releasePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(Exception ignored){}
   }
   working.set(false);
  }
 }
 static Object linkPack(Context c,Uri tree,Function2<String,Float,Unit> progress,Continuation<?> job)throws Exception{
  try{bind(c,tree,false,(label,f)->progress.invoke(label,f),job);}
  catch(SecurityException denied){throw new IOException("Grant read access to the local MOSS-S24 folder.",denied);}
  return Unit.INSTANCE;
 }
 static void reopen(Context c,Uri selected,Continuation<?> job,Report progress)throws Exception{
  if(selected!=null||active!=null)return;
  String interrupted=settings(c).getString("inProgress",null);
  if(interrupted!=null){
   settings(c).edit().remove("inProgress").commit();
   throw new IOException("Previous setup stopped at "+interrupted+". Select MOSS-S24 to retry.");
  }
  String uri=settings(c).getString(TREE,null);
  if(uri==null)return;
  try{bind(c,Uri.parse(uri),true,progress,job);}
  catch(java.util.concurrent.CancellationException e){throw e;}
  catch(Exception ex){throw new IOException("Shared MOSS unavailable. Select MOSS-S24 again. "+ex.getMessage(),ex);}
 }
 // Only the rendering thread creates this view, with the backend stopped.
 // Never replace original pack files, descriptors, grants, or verification stamps.
 private static volatile Session selection;
 static File launchDir(String model,File stock) {
  Session chosen=selection;
  return ID.equals(model) && chosen!=null ? chosen.dir : stock;
 }
 static void clearSelection() {
  Session old=selection;
  selection=null;
  if(old!=null){
   old.close();
   try{java.nio.file.Files.deleteIfExists(old.tokenizer.toPath());}catch(IOException ignored){}
  }
 }
 static void select(Context c,File stock,Map<String,File> overrides)throws Exception {
  if(selection!=null)throw new IOException("A model selection is already active.");
  Session shared=active;
  if(shared!=null)shared.check();
  Session view=new Session(c,new File(c.getNoBackupFilesDir(),"studio-selected/moss_image"));
  try{
   for(int i=0;i<NAMES.length;i++){
    File dest=view.file(i);
    // Only unlink the five fixed names in this internal, transient directory.
    java.nio.file.Files.deleteIfExists(dest.toPath());
    if(dest.equals(view.tokenizer)){
     File original=shared==null?new File(stock,NAMES[i]):shared.tokenizer;
     JSONObject spec=manifest(c).getJSONObject(NAMES[i]);
     view.tokenizerBytes=spec.getLong("bytes");
     // Android may deny hard links. Give the host and the bridge the same verified file.
     StudioTokenizer.stageSelection(original,dest,view.tokenizerBytes,spec.getString("sha256"));
     view.files[i]=ParcelFileDescriptor.open(dest,ParcelFileDescriptor.MODE_READ_ONLY);
    } else {
     File chosen=overrides.get(NAMES[i]);
     if(chosen!=null || shared==null) {
      view.files[i]=chosen!=null ? StudioFiles.openWeight(c,chosen) : ParcelFileDescriptor.open(new File(stock,NAMES[i]),ParcelFileDescriptor.MODE_READ_ONLY);
     } else view.files[i]=ParcelFileDescriptor.dup(shared.files[i].getFileDescriptor());
     Os.symlink("/proc/self/fd/"+view.files[i].getFd(),dest.getAbsolutePath());
    }
    view.stamps[i]=view.info(i);
   }
   view.check();
   selection=view;
  }finally{
   if(selection!=view){
    view.close();
    try{java.nio.file.Files.deleteIfExists(view.tokenizer.toPath());}catch(IOException ignored){}
   }
  }
 }
 static java.lang.Process startShared(ProcessBuilder pb,String model)throws Exception{
  Session s=SharedH3.forLaunch(model);
  if(s==null){
   s=selection;
   if(s==null)s=active;
   if(!ID.equals(model)||s==null)return pb.start();
  }
  s.check();
  return launch(pb,s);
 }
 static final class BridgeFailure extends IOException {
  BridgeFailure(String detail){super(detail);}
 }
 // The bridge never includes paths or document IDs. Report the failed operation
 // instead of guessing that users chose the wrong folder.
 private static String stopped(java.lang.Process p) {
  try {
   if(p.waitFor(500,TimeUnit.MILLISECONDS)){
    String line=new BufferedReader(new InputStreamReader(p.getInputStream())).readLine();
    if(line!=null && line.startsWith("Shared MOSS: E"))return line.substring(14);
    return "Native reader exited ("+p.exitValue()+").";
   }
  }catch(Exception ignored){}
  return "Native reader did not reply.";
 }
 static java.lang.Process launch(ProcessBuilder pb,Session s)throws Exception{
  String socket="pgl-moss-"+UUID.randomUUID().toString();
  List<String> cmd=new ArrayList<>();
  cmd.add(s.bridge);cmd.add(socket);cmd.add(s.dir.getAbsolutePath());
  FileDescriptor[] handles=new FileDescriptor[NAMES.length];
  for(int i=0;i<handles.length;i++){
   cmd.add(Integer.toString(s.files[i].getFd()));handles[i]=s.files[i].getFileDescriptor();
  }
  cmd.addAll(pb.command());
  pb.command(cmd);
  // The model directory and engine environment now resolve to the same file.
  if(s.h3)pb.environment().put("PG_H3_SHARED","1");
  else pb.environment().put("SD_QWEN35_TOKENIZER",s.tokenizer.getAbsolutePath());
  java.lang.Process process=pb.start();
  boolean ok=false;
  try{
   long deadline=SystemClock.elapsedRealtime()+5500;
   LocalSocketAddress addr=new LocalSocketAddress(socket,LocalSocketAddress.Namespace.ABSTRACT);
   while(process.isAlive()&&SystemClock.elapsedRealtime()<deadline){
    try(LocalSocket client=new LocalSocket()){
     try{client.connect(addr);}catch(IOException pending){Thread.sleep(30);continue;}
     client.setSoTimeout(5000);
     if(client.getPeerCredentials().getUid()!=android.os.Process.myUid())throw new IOException("Invalid model reader.");
     client.setFileDescriptorsForSend(handles);
     client.getOutputStream().write(new byte[]{'M'});
     int result;
     try {
      InputStream reply=client.getInputStream();
      result=reply.read();
      if(result=='E'){
       StringBuilder reason=new StringBuilder();
       for(int j=0;j<144;j++){
        int ch=reply.read();
        if(ch<32 || ch>126)break;
        reason.append((char)ch);
       }
       throw new BridgeFailure(reason.toString());
      }
     }catch(BridgeFailure reason){throw reason;}
     catch(IOException io){throw new BridgeFailure("Model handoff: "+io.getClass().getSimpleName()+". "+stopped(process));}
     if(result!='Y' && result!='D')throw new BridgeFailure(stopped(process));
     s.direct=result=='D';
     ok=true;
     return process;
    }
   }
   throw new BridgeFailure(stopped(process));
  }finally{if(!ok)process.destroy();}
 }
 static void disconnect(Context c,boolean forgetLink){
  Session prior=active;
  active=null;
  if(prior!=null)prior.close();
  if(forgetLink)forget(c);
 }
 static void forget(Context c){
  SharedPreferences p=settings(c);
  String tree=p.getString(TREE,null);
  boolean owned=p.getBoolean("ownRead",false);
  p.edit().clear().apply();
  releaseRead(c,tree,owned);
 }
}

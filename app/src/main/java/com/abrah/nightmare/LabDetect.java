package com.abrah.nightmare;
import android.app.AlertDialog;
import android.graphics.*;
import java.io.*;
import java.util.*;
import java.nio.file.*;
import com.abrah.nightmare.detail.PartDetector;
import com.abrah.nightmare.detail.YoloDecode.Box;
import static com.abrah.nightmare.Lab.*;

final class LabDetect {
 static void install()throws IOException{
  PartDetector detector=PartDetector.INSTANCE;
  if(detector.isInstalled(app))return;
  File dir=detector.dir(app);
  if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Not enough storage for detectors");
  for(String file:new String[]{"face_yolov8n.onnx","hand_yolov8n.onnx"}){
   File tmp=new File(dir,file+".install");
   try(InputStream stream=app.getAssets().open("lab/"+file)){
    if(Files.copy(stream,tmp.toPath(),StandardCopyOption.REPLACE_EXISTING)!=12265726L)throw new IOException("Incomplete detector file");
   }
   Files.move(tmp.toPath(),new File(dir,file).toPath(),StandardCopyOption.REPLACE_EXISTING);
  }
  Files.write(new File(dir,".rev").toPath(),new byte[]{49});
  detector.refresh(app);
  if(!detector.isInstalled(app))throw new IOException("Detector revision mismatch");
 }
 static void find(LabEdit edit,boolean hand){
  if(edit.working||edit.detecting||LabRuntime.low()){note("Please wait for memory or the current task.");return;}
  edit.detecting=true;
  note("Looking for "+(hand?"hands":"faces")+" locally…");
  LabEdit.worker.execute(()->{
   try{
    install();
    PartDetector.Part part=hand?PartDetector.Part.HAND:PartDetector.Part.FACE;
    List<Box> boxes=PartDetector.INSTANCE.detect(app,edit.source,part,0.30f);
    if(boxes==null)throw new IOException("Detector unavailable");
    main.post(()->{
     if(!edit.dialog.isShowing()||edit.a.isDestroyed())return;
     if(boxes.isEmpty()){note("No confident match. Paint a mask instead.");return;}
     String name=hand?"Hand":"Face";
     String[] labels=new String[boxes.size()];
     for(int i=0;i<labels.length;i++){
      Box b=boxes.get(i);
      int center=Math.round(50*(b.getX1()+b.getX2())/edit.source.getWidth());
      labels[i]=name+" "+(i+1)+" • "+center+"% from left • "+Math.round(100*b.getScore())+"% match";
     }
     if(boxes.size()==1)apply(edit,boxes.get(0),hand);
     else new AlertDialog.Builder(edit.a).setTitle("Replace mask with…").setItems(labels,(d,i)->apply(edit,boxes.get(i),hand)).setNegativeButton("Cancel",null).show();
    });
   }catch(Exception|LinkageError|OutOfMemoryError ex){note("Detection failed. "+ex.getMessage());}
   finally{main.post(()->edit.detecting=false);PartDetector.INSTANCE.trim();}
  });
 }
 static void apply(LabEdit e,Box box,boolean hand){
  Bitmap mask=e.brush.mask;
  float x=(float)mask.getWidth()/e.source.getWidth(),y=(float)mask.getHeight()/e.source.getHeight();
  RectF rect=new RectF(box.getX1()*x,box.getY1()*y,box.getX2()*x,box.getY2()*y);
  rect.inset(-rect.width()*.08f,-rect.height()*.08f);
  if(!rect.intersect(0,0,mask.getWidth(),mask.getHeight()))return;
  mask.eraseColor(Color.TRANSPARENT);
  Paint p=new Paint(1);p.setColor(0xff32e3ec);Canvas canvas=new Canvas(mask);
  if(hand)canvas.drawRoundRect(rect,rect.width()*.22f,rect.height()*.22f,p);else canvas.drawOval(rect,p);
  e.brush.invalidate();e.size.setSelection(3);e.denoise.setProgress(hand?35:25);
  note("Review the mask, adjust it if needed, then tap Refine.");
 }
}

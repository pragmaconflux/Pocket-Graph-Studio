package com.abrah.nightmare;

import android.graphics.Bitmap;
import static com.abrah.nightmare.LabTiles.*;

final class LabBlend {
 static boolean available;
 static {
  try{System.loadLibrary("labblend");available=true;}catch(LinkageError ignored){}
 }
 static native boolean mergeBand(int[] dst,int[] src,int[] mask,byte[] fx,byte[] fy,int w,int h);
 static void merge(Bitmap dst,Bitmap input,Bitmap mask,int x,int y,int ox,int oy){
  int w=input.getWidth(),height=input.getHeight(),rows=Math.min(height,48);
  if(mask==null&&ox==0&&oy==0){
   new android.graphics.Canvas(dst).drawBitmap(input,(float)x,(float)y,null);return;
  }
  byte[] fx=new byte[w],fy=new byte[rows];
  for(int i=0;i<w;i++)fx[i]=(byte)fade(i,ox);
  int[] from=new int[w*rows],to=new int[w*rows],alpha=mask==null?null:new int[w*rows];
  for(int j=0;j<height;j+=rows){
   int count=Math.min(rows,height-j);
   for(int k=0;k<count;k++)fy[k]=(byte)fade(j+k,oy);
   dst.getPixels(from,0,w,x,y+j,w,count);input.getPixels(to,0,w,0,j,w,count);
   if(mask!=null)mask.getPixels(alpha,0,w,0,j,w,count);
   boolean done=false;
   if(available)try{done=mergeBand(from,to,alpha,fx,fy,w,count);}catch(LinkageError ex){available=false;}
   if(!done)for(int k=0;k<count;k++)for(int i=0;i<w;i++){
    int index=k*w+i,a=(fx[i]&255)*(fy[k]&255)/255;
    if(mask!=null)a=a*(alpha[index]&255)/255;
    from[index]=blend(from[index],to[index],a);
   }
   dst.setPixels(from,0,w,x,y+j,w,count);
  }
 }
}

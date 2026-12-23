package com.abrah.nightmare;
final class LabTiles {
 static int[] axis(int length,int side){
  if(length<=0||side<256)throw new IllegalArgumentException();
  if(length<=side)return new int[]{0};
  int span=length-side,count=(span+side-129)/(side-128);
  int[] starts=new int[count+1];
  for(int i=0;i<=count;i++)starts[i]=(int)Math.round((double)i*span/count);
  return starts;
 }
 static int fade(int x,int overlap){
  if(overlap<=0||x>=overlap)return 255;
  double t=(x+0.5)/overlap;
  return (int)Math.round(255*t*t*(3-2*t));
 }
 static int blend(int from,int to,int weight){
  if(weight==0)return from;
  if(weight==255)return to;
  int out=0xff000000;
  for(int shift=0;shift<=16;shift+=8)
   out|=((((from>>>shift)&255)*(255-weight)+((to>>>shift)&255)*weight+127)/255)<<shift;
  return out;
 }
 static int round64(double size){return Math.max(512,64*(int)Math.round(size/64));}
}

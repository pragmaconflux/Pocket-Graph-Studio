package com.abrah.nightmare;
import static com.abrah.nightmare.LabTiles.*;
public class TileCheck {
 public static void main(String[] args){
  int tests=0;
  for(int edge:new int[]{512,768,1024})for(int n=1;n<=4096;n++){
   int[] start=axis(n,edge);assert start[0]==0;
   if(n>edge)assert start[start.length-1]+edge==n;
   for(int i=1;i<start.length;i++){
    assert start[i]>start[i-1];assert start[i-1]+edge-start[i]>=128;
   }
   tests++;
  }
  for(int size=1;size<=1024;size++){
   int last=0;
   for(int x=0;x<size;x++){
    int a=fade(x,size);assert a>=last&&a<=255;last=a;
    assert Math.abs(a+fade(size-1-x,size)-255)<=1;
   }
  }
  assert blend(0xff000000,0xffffffff,0)==0xff000000;
  assert blend(0xff000000,0xffffffff,255)==0xffffffff;
  assert blend(0xff000000,0xffffffff,128)==0xff808080;
  for(int a=0;a<=255;a++)assert blend(0xffcc8942,0xffcc8942,a)==0xffcc8942;
  System.out.println("PASS • "+tests+" tile layouts, overlap, feather monotonicity and blending");
 }
}

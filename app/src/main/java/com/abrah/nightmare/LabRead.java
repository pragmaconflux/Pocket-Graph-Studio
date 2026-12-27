package com.abrah.nightmare;
import java.io.*;
import java.security.*;
final class LabRead {
 interface Progress {void on(long offset);}
 static byte[] digest(InputStream input,long length,Progress progress)throws Exception{
  return digest(input,length,progress,null);
 }
 static byte[] digest(InputStream input,long length,Progress progress,OutputStream copy)throws Exception{
  byte[] block=new byte[65536];
  MessageDigest sha=MessageDigest.getInstance("SHA-256");
  long offset=0;
  while(offset<length){
   int n=input.read(block,0,(int)Math.min(length-offset,block.length));
   if(n<=0)throw new EOFException("Model read stopped at byte "+offset);
   sha.update(block,0,n);
   if(copy!=null)copy.write(block,0,n);
   offset+=n;
   progress.on(offset);
  }
  if(input.read()!=-1)throw new IOException("Model size changed during verification");
  return sha.digest();
 }
}

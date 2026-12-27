package com.abrah.nightmare;
import java.util.Map;
import java.util.Locale;

final class LabPolicy {
 static boolean v75(String model){
  if(model==null)return false;
  String soc=model.trim().toUpperCase(Locale.ROOT);
  return soc.equals("SM8650")||soc.startsWith("SM8650-")||soc.equals("SM8650P");
 }
 static int defaults(String soc){return v75(soc)?1:0;}
 static int stride(int mode){return mode==0?1:mode==2?4:2;}
 static int apply(Map<String,String> env,String model,String soc,int mode,long free,long threshold){
  if(!"moss_image".equals(model)||mode==0||mode>2||mode<0)return 0;
  boolean small=free<threshold+(1200L<<20);
  // Retain longer embeddings when there is headroom. Keep the low-memory path bounded.
  long headroom=free-threshold;
  int cap=small?16:headroom<(2400L<<20)?32:headroom>=(5120L<<20)?128:headroom>=(4096L<<20)?112:v75(soc)?96:64;
  env.put("NM_TE_CACHE","1");
  env.put("NM_TE_CACHE_MB",Integer.toString(cap));
  // The engine checks for pure-noise Euler flow, matching dimensions and an empty mask.
  // Never request this experiment on the external NPU or with spectrum extrapolation.
  if(mode==2&&!env.containsKey("NM_MOSS_EXTERN")&&!env.containsKey("NM_SPECTRUM"))
   env.put("NM_LOWRES","2");
  return cap;
 }
}

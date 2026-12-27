package com.abrah.nightmare;
import java.util.*;
public class PolicyCheck {
 public static void main(String[] args){
  String[] ids={"SM8650","SM8650-AC","SM8750","Exynos 2400","SM8650-other","SM86500"};
  for(String chip:ids){
   assert LabPolicy.defaults(chip)==(chip.equals("SM8650")||chip.startsWith("SM8650-")?1:0);
   for(int mode=0;mode<=2;mode++)for(boolean low:new boolean[]{true,false})for(String blocked:new String[]{"","NM_MOSS_EXTERN","NM_SPECTRUM"}){
    Map<String,String> env=new HashMap<>();if(!blocked.isEmpty())env.put(blocked,"1");
    env.put("GGML_HEXAGON_W8A8","0");Map<String,String> start=new HashMap<>(env);
    long free=(low?600L:3500L)<<20;
    assert LabPolicy.apply(env,"other",chip,mode,free,400L<<20)==0&&env.equals(start);
    int cap=LabPolicy.apply(env,"moss_image",chip,mode,free,400L<<20);
    assert mode!=0||env.equals(start);
    assert cap==(mode==0?0:low?16:LabPolicy.v75(chip)?96:64);
    assert "0".equals(env.get("GGML_HEXAGON_W8A8"));
    assert env.containsKey("NM_LOWRES")== (mode==2&&blocked.isEmpty());
   }
  }
  System.out.println("PASS hardware defaults, memory caps, draft exclusions and unrelated model isolation");
 }
}

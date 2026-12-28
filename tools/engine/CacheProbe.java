import android.graphics.Bitmap;
import com.abrah.nightmare.*;
import java.util.*;

class CacheProbe {
    public static void main(String[] args)throws Exception{
        var g=StudioTemplate.SHARP.create("a".repeat(64));
        var up=g.getNodes().stream().filter(x->x.getKind()==StudioType.UPSCALE).findFirst().orElseThrow();
        var params=new LinkedHashMap<>(up.getParams());
        params.put("filter","Neural");
        g=g.replace(up.copy(up.getId(),up.getKind(),up.getX(),up.getY(),params,up.getIns(),up.getWidth(),up.getExtra(),up.getCollapsed(),up.getGroup(),up.getTint()));
        int prev=up.getId();
        for(int i=0;i<2;i++){
            g=g.add(StudioType.SHARP,0f,0f);
            var node=g.getNodes().getLast();
            g=g.connect(prev,node.getId(),"image");
            prev=node.getId();
        }
        g=g.connect(prev,g.saveNode().getId(),"images");
        var stages=StudioPipelineKt.pipeline(g).getStages();
        System.out.println("Pipeline "+stages.stream().map(x->x.getNode().getKind()).toList());
        var n=stages.get(1).getNode();
        var second=stages.get(2).getNode();
        if(!n.getParams().equals(second.getParams()))throw new AssertionError();
        float amount=Float.parseFloat(n.getParams().get("sharpen"));
        int radius=Integer.parseInt(n.getParams().get("radius"));
        System.out.println(n.getParams());
        for(boolean mutable:new boolean[]{false,true}){
            var cache=new StudioStageCache();
            int[] pixels=new int[257*257];
            Arrays.fill(pixels,0xff646464);
            pixels[pixels.length/2]=0xff828282;
            var input=new Bitmap(257,257,mutable,pixels);
            var original=input.copy(Bitmap.Config.ARGB_8888,false);
            // Same lookup, execution, store order as StudioActivity when resources permit.
            if(cache.find(n,input)!=null)throw new AssertionError();
            var first=StudioVision.INSTANCE.sharpen(input,amount,radius,()->false);
            cache.store(n,input,first);
            var repeat=cache.find(n,original);
            var hit=cache.find(second,first);
            var expected=StudioVision.INSTANCE.sharpen(first.copy(Bitmap.Config.ARGB_8888,false),amount,radius,()->false);
            var actual=hit!=null?hit:StudioVision.INSTANCE.sharpen(first.copy(Bitmap.Config.ARGB_8888,false),amount,radius,()->false);
            if(hit!=null || !actual.sameAs(expected) || actual.center()!=152 || (repeat!=null)==mutable)
                throw new AssertionError("Incorrect cache behavior for mutable="+mutable);
            System.out.printf("mutable=%b inPlace=%b originalHits=%b secondHits=%b source=%d first=%d second=%d uncachedSecond=%d pixelsEqual=%b%n",
                mutable,input==first,repeat!=null,hit!=null,original.center(),first.center(),actual.center(),expected.center(),actual.sameAs(expected));
        }
    }
}

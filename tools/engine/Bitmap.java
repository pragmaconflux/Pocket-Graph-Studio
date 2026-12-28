package android.graphics;
import java.util.Arrays;
// Narrow ARGB_8888 in-memory double for testing the host JVM only. Opaque inputs.
public class Bitmap {
    public enum Config { ARGB_8888 }
    private int[] p;
    private final int w,h;
    private final boolean mutable;
    public Bitmap(int w,int h,boolean mutable,int[] pixels) {
        this.w=w;this.h=h;this.mutable=mutable;this.p=pixels.clone();
    }
    public int getWidth(){return w;}
    public int getHeight(){return h;}
    public boolean isMutable(){return mutable;}
    public int getAllocationByteCount(){return 4*w*h;}
    public Config getConfig(){return Config.ARGB_8888;}
    public ColorSpace getColorSpace(){return null;}
    public boolean sameAs(Bitmap other){return w==other.w && h==other.h && Arrays.equals(p,other.p);}
    public void recycle(){p=null;}
    public Bitmap copy(Config config,boolean canWrite){return new Bitmap(w,h,canWrite,p);}
    public void getPixels(int[] a,int offset,int stride,int x,int y,int width,int height){
        for(int i=0;i<height;i++)System.arraycopy(p,(y+i)*w+x,a,offset+i*stride,width);
    }
    public void setPixels(int[] a,int offset,int stride,int x,int y,int width,int height){
        if(!mutable)throw new IllegalStateException();
        for(int i=0;i<height;i++)System.arraycopy(a,offset+i*stride,p,(y+i)*w+x,width);
    }
    public int center(){return p[p.length/2]&255;}
}

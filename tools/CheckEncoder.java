package com.abrah.nightmare;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;

public class CheckEncoder {
    interface Case { void run() throws Exception; }
    static void rejected(String why,Case test) throws Exception {
        try { test.run(); throw new AssertionError("accepted "+why); }
        catch (StudioEncoder.Invalid e) {
            if (!e.diagnostic.contains(why)) throw e;
            System.out.println("Rejected "+e.diagnostic);
        }
    }
    public static void main(String[] args) throws Exception {
        Path whole=Paths.get(args[0]), dir=Paths.get(args[1]);
        String[] names={"Huihui-05.part","Huihui-03.part","Huihui-02.part","Huihui-01.part","Huihui-04.part"};
        int[] sequence=StudioEncoder.order(names);
        if (!Arrays.equals(sequence,new int[]{3,2,1,4,0})) throw new AssertionError();
        rejected("missing",()->StudioEncoder.order(Arrays.copyOf(names,4)));
        rejected("duplicate",()->StudioEncoder.order(new String[]{names[0],"Huihui-05 (1).part"}));
        rejected("unexpected",()->StudioEncoder.order(new String[]{"other.part"}));
        // Test the actual split hashes even if only the original GGUF is on this PC.
        // Use bounded views of the original bytes so no duplicate transfer pack is needed.
        StudioEncoder.Source pieces=i->{
            if(Files.isDirectory(dir))return Files.newInputStream(dir.resolve(names[sequence[i]]));
            var in=Files.newInputStream(whole);
            try { in.skipNBytes((long)i<<30); }
            catch(IOException ex){in.close();throw ex;}
            return new FilterInputStream(in){
                long left=Math.min(1L<<30,StudioEncoder.BYTES-((long)i<<30));
                @Override public int read()throws IOException{
                    if(left<=0)return -1;
                    int value=super.read();if(value>=0)left--;return value;
                }
                @Override public int read(byte[] b,int off,int n)throws IOException{
                    if(n==0)return 0;
                    if(left<=0)return -1;
                    int got=super.read(b,off,(int)Math.min(left,n));
                    if(got>0)left-=got;
                    return got;
                }
            };
        };
        rejected("short part=1",()->StudioEncoder.verify(false,i->new ByteArrayInputStream(new byte[7]),null,()->{},n->{}));
        rejected("part=1 bytes=",()->StudioEncoder.verify(true,i->new FilterInputStream(pieces.open(i)) {
            boolean first=true;
            @Override public int read(byte[] b,int off,int len) throws IOException {
                int n=super.read(b,off,len);
                if(first && n>0) { b[off]^=1; first=false; }
                return n;
            }
        },null,()->{},n->{}));
        rejected("extra part=1",()->StudioEncoder.verify(true,i->new SequenceInputStream(pieces.open(i),new ByteArrayInputStream(new byte[1])),null,()->{},n->{}));
        try {
            StudioEncoder.verify(false,i->Files.newInputStream(whole),null,()->{throw new java.util.concurrent.CancellationException();},n->{});
            throw new AssertionError();
        } catch(java.util.concurrent.CancellationException expected) {}
        String single=StudioEncoder.verify(false,i->Files.newInputStream(whole),null,()->{},n->System.out.println("GGUF "+n+"/5"));
        Path copy=Files.createTempFile("pg-encoder-check",".tmp");
        try {
            String joined;
            try(OutputStream dst=Files.newOutputStream(copy)) {
                joined=StudioEncoder.verify(true,pieces,dst,()->{},n->System.out.println("Split "+n+"/5"));
            }
            if (!joined.equals(single) || Files.size(copy)!=StudioEncoder.BYTES || Files.mismatch(whole,copy)!=-1) throw new AssertionError();
            System.out.println("Both forms verified and reassembled file identical. SHA-256 "+joined);
        } finally { Files.deleteIfExists(copy); }
    }
}

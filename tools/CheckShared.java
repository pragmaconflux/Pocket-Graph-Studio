package com.abrah.nightmare;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;
public class CheckShared {
    public static void main(String[] args)throws Exception {
        JSONArray pack=new JSONObject(Files.readString(Path.of("app/src/main/assets/pocket-moss.json"))).getJSONArray("files");
        long total=0;
        for (int i=0;i<pack.length();i++) {
            var f=pack.getJSONObject(i);
            var file=Path.of(args[0],f.getString("local"));
            long length=f.getLong("bytes");
            long[] last={0};
            try(InputStream in=Files.newInputStream(file)){
                var hash=LabRead.digest(in,length,n->{
                    if(n<=last[0]||n>length||n-last[0]>65536)throw new AssertionError("Invalid progress");
                    last[0]=n;
                });
                if(last[0]!=length||!HexFormat.of().formatHex(hash).equals(f.getString("sha256")))throw new AssertionError(file);
            }
            total+=length;
            System.out.println("Verified "+file.getFileName()+" cumulative bytes "+total);
        }
        for(int n:new int[]{9,11})try{
            LabRead.digest(new ByteArrayInputStream(new byte[n]),10,off->{});
            throw new AssertionError("Bad stream accepted");
        }catch(IOException expected){}
        try{
            LabRead.digest(new ByteArrayInputStream(new byte[65537]),65537,off->{throw new java.util.concurrent.CancellationException();});
            throw new AssertionError("Cancel ignored");
        }catch(java.util.concurrent.CancellationException expected){}
        System.out.println("Short, oversized, cancelled and real model streams passed.");
    }
}

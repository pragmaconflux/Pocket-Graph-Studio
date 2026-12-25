package com.abrah.nightmare;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.CancellationException;
import org.json.*;
import com.abrah.nightmare.StudioFileCheck.Stamp;

public class Check056 {
    static void require(boolean result){if(!result)throw new AssertionError();}
    static Stamp meta(long size,long modified,long changed){return new Stamp(9,10,size,modified,changed);}
    static final Stamp BASE=meta(4,100,200);
    static byte[] good,bad;
    static int reads;
    static Stamp run(byte[] hashes[], Stamp... observations)throws Exception{
        reads=0;
        return StudioFileCheck.verify("dit.gguf",4,HexFormat.of().formatHex(good),BASE,retry->{
            require(retry==(reads==1));
            return hashes[reads++];
        },()->observations[reads-1]);
    }
    static void reject(String reason,byte[][] hashes,Stamp... stats)throws Exception{
        try{run(hashes,stats);throw new AssertionError("Accepted "+reason);}
        catch(StudioFileCheck.Failure e){require(e.getMessage().contains(reason));}
    }
    public static void main(String[] args)throws Exception{
        good=MessageDigest.getInstance("SHA-256").digest(new byte[]{1,2,3,4});
        bad=MessageDigest.getInstance("SHA-256").digest(new byte[]{1,2,3,5});
        var changed=meta(4,100,201);
        var modified=meta(4,101,201);
        require(run(new byte[][]{good},BASE)==BASE && reads==1);
        require(run(new byte[][]{good},changed).key().equals("9:10:4:100:201") && reads==1);
        require(run(new byte[][]{bad,good},modified,modified)==modified && reads==2);
        require(run(new byte[][]{good,good},modified,meta(4,101,202)).changed==202 && reads==2);
        reject("still being updated",new byte[][]{good,good},modified,meta(4,102,202));
        require(reads==2);
        reject("Checksum mismatch",new byte[][]{bad},BASE);
        reject("Checksum mismatch",new byte[][]{bad,bad},changed,changed);
        reject("Checksum mismatch",new byte[][]{good,bad},modified,modified);
        reject("switched files",new byte[][]{good},new Stamp(9,11,4,100,200));
        reject("switched files",new byte[][]{good},new Stamp(11,10,4,100,200));
        reject("Wrong size",new byte[][]{good},meta(3,100,200));
        reject("Wrong size",new byte[][]{good},meta(5,100,200));
        reject("No valid checksum",new byte[][]{null},BASE);
        try{
            StudioFileCheck.verify("dit.gguf",4,"",BASE,retry->{throw new CancellationException();},()->BASE);
            throw new AssertionError();
        }catch(CancellationException ok){}
        System.out.println("PASS metadata refresh, bounded retry, bad checksums, replacement, size, cancellation");
        var list=new JSONObject(Files.readString(Path.of("app/src/main/assets/pocket-moss.json"))).getJSONArray("files");
        for(int i=0;i<list.length();i++){
            var part=list.getJSONObject(i);
            if(!part.getString("local").equals("dit.gguf"))continue;
            long length=part.getLong("bytes");
            reads=0;
            try(FileInputStream stream=new FileInputStream(Path.of(args[0],"dit.gguf").toFile())){
                var verified=StudioFileCheck.verify("dit.gguf",length,part.getString("sha256"),meta(length,100,200),retry->{
                    require(retry==(reads++==1));
                    stream.getChannel().position(0);
                    return LabRead.digest(stream,length,offset->{});
                },()->meta(stream.getChannel().size(),101,200+reads));
                require(reads==2 && verified.key().equals("9:10:"+length+":101:202"));
                System.out.println("PASS two real full SHA-256 reads on dit.gguf, "+length+" bytes per pass, simulated timestamp shift");
                return;
            }
        }
        throw new AssertionError("Missing model manifest entry");
    }
}

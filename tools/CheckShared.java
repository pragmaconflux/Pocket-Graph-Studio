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
            if(file.getFileName().toString().equals("tokenizer.json")){
                var tmp=Files.createTempDirectory("studio-cache-test");
                try {
                    var dest=tmp.resolve("tokenizer.json").toFile();
                    String hash=f.getString("sha256");
                    StudioTokenizer.Source read=()->Files.newInputStream(file);
                    StudioTokenizer.ensure(dest,length,hash,read,off->{});
                    if(Files.mismatch(file,dest.toPath())!=-1)throw new AssertionError("Staging");
                    StudioTokenizer.ensure(dest,length,hash,()->{throw new AssertionError("Unnecessary copy");},off->{});
                    try(var bad=new RandomAccessFile(dest,"rw")){bad.write(0);}
                    try{
                        StudioTokenizer.ensure(dest,length,hash,()->new ByteArrayInputStream(new byte[3]),off->{});
                        throw new AssertionError("Short data");
                    }catch(EOFException expected){}
                    try{
                        StudioTokenizer.ensure(dest,length,hash,()->new FileInputStream(dest),off->{});
                        throw new AssertionError("Corrupt source");
                    }catch(IOException expected){}
                    if(tmp.resolve("tokenizer.json.install").toFile().exists())throw new AssertionError("Partial file");
                    StudioTokenizer.ensure(dest,length,hash,read,off->{});
                    if(Files.mismatch(file,dest.toPath())!=-1)throw new AssertionError("Repair");
                    System.out.println("Tokenizer staging, offline reuse, damaged copy repair and digest rejection passed");
                    var dir=Files.createDirectory(tmp.resolve("moss_image"));
                    var host=dir.resolve("tokenizer.json");
                    var env=StudioTokenizer.inModel(dir.toFile());
                    // Exercise the alternate-encoder session with private and shared sources.
                    for(File original : new File[]{file.toFile(), dest}) {
                        StudioTokenizer.stageSelection(original,env,length,hash);
                        if(Files.isSymbolicLink(host) || Files.isSameFile(host,original.toPath()) ||
                           Files.mismatch(original.toPath(),host)!=-1) throw new AssertionError("Selection must be an independent copy");
                        Files.delete(host);
                        if(Files.mismatch(file,dest.toPath())!=-1)throw new AssertionError("Source changed after cleanup");
                    }
                    try {
                        StudioTokenizer.stageSelection(dest,env,length,"0".repeat(64));
                        throw new AssertionError("Invalid tokenizer digest accepted");
                    } catch(IOException expected) {
                        if(Files.exists(host) || Files.exists(dir.resolve("tokenizer.json.install")))
                            throw new AssertionError("Failed selection left partial data");
                    }
                    System.out.println("Private and shared selection copies, cleanup and checksum rejection passed");
                    var oldTarget=tmp.resolve("original.txt");
                    Files.writeString(oldTarget,"leave the shared source untouched");
                    try {
                        try {
                            Files.createSymbolicLink(host,oldTarget);
                            System.out.println("Testing a 0.3.8 tokenizer link");
                        } catch(UnsupportedOperationException|FileSystemException blocked) {
                            if(Files.exists(host,LinkOption.NOFOLLOW_LINKS))throw blocked;
                            Files.writeString(host,"unusable cache");
                            System.out.println("No host symlink privileges, testing regular stale file");
                        }
                        StudioTokenizer.Source offline=()->{throw new AssertionError("Unexpected provider read");};
                        StudioTokenizer.prepare(dir.toFile(),length,hash,offline,off->{});
                        if(Files.isSymbolicLink(host) || !Files.isSameFile(host,env.toPath()) ||
                           Files.mismatch(host,file)!=-1 || dest.exists() ||
                           !Files.readString(oldTarget).equals("leave the shared source untouched"))
                            throw new AssertionError("Upgrade must replace the link with one local file");
                        StudioTokenizer.prepare(dir.toFile(),length,hash,offline,off->{});
                        Files.delete(host);
                        StudioTokenizer.prepare(dir.toFile(),length,hash,read,off->{});
                        if(Files.mismatch(host,file)!=-1)throw new AssertionError("Clean setup");
                        try(var bad=new RandomAccessFile(host.toFile(),"rw")){bad.write(0);}
                        StudioTokenizer.prepare(dir.toFile(),length,hash,read,off->{});
                        if(Files.mismatch(host,file)!=-1)throw new AssertionError("Repair after migration");
                        System.out.println("Tokenizer 0.3.8 migration, host path, cold reuse, clean setup and repair passed");
                    }finally{
                        Files.deleteIfExists(host);
                        Files.deleteIfExists(dir.resolve("tokenizer.json.install"));
                        Files.deleteIfExists(dir);
                        Files.deleteIfExists(oldTarget);
                    }
                }finally{
                    Files.deleteIfExists(tmp.resolve("tokenizer.json.install"));
                    Files.deleteIfExists(tmp.resolve("tokenizer.json"));
                    Files.deleteIfExists(tmp);
                }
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

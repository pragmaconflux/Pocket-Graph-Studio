package com.abrah.nightmare;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

/** Only tokenizer.json is staged. Model weights always remain in the selected folder. */
final class StudioTokenizer {
    interface Source { InputStream open() throws IOException; }
    private static String hex(byte[] hash) {
        StringBuilder out=new StringBuilder();
        for(byte b:hash) out.append(String.format(Locale.ROOT,"%02x",b&255));
        return out.toString();
    }
    private static boolean matches(File file,long size,String sha,LabRead.Progress progress) throws Exception {
        if(Files.isSymbolicLink(file.toPath()) || !file.isFile() || file.length()!=size)return false;
        try(InputStream in=new FileInputStream(file)){
            return sha.equalsIgnoreCase(hex(LabRead.digest(in,size,progress)));
        }
    }
    // The native host opens model_dir/tokenizer.json before the Qwen engine
    // consults SD_QWEN35_TOKENIZER. Both must see one normal file.
    static File inModel(File model) { return new File(model,"tokenizer.json"); }
    static void prepare(File model,long size,String sha,Source source,LabRead.Progress progress) throws Exception {
        File dest=inModel(model);
        File legacy=inModel(model.getParentFile());
        if(!matches(dest,size,sha,progress)) {
            if(matches(legacy,size,sha,progress)){
                // Atomic replacement removes an old link itself, never its target.
                Files.move(legacy.toPath(),dest.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            } else {
                ensure(dest,size,sha,source,progress);
            }
        }
        if(Files.isSymbolicLink(dest.toPath()) || !dest.isFile() || !dest.canRead() || dest.length()!=size)
            throw new IOException("Cannot open tokenizer.json in the local model directory");
    }
    static void stageSelection(File original,File dest,long size,String sha) throws Exception {
        // The caller removes the previous selection first, including any legacy hard link.
        if(Files.exists(dest.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Cannot replace the previous tokenizer selection.");
        ensure(dest,size,sha,()->new FileInputStream(original),off->{});
    }
    static void ensure(File dest,long size,String sha,Source source,LabRead.Progress progress) throws Exception {
        if(!dest.getName().equals("tokenizer.json") || size<1 || size>32L*1024*1024)
            throw new IOException("Invalid tokenizer manifest");
        if(matches(dest,size,sha,progress)) return;
        File temp=new File(dest.getParentFile(),"tokenizer.json.install");
        Files.deleteIfExists(temp.toPath());
        try {
            try(InputStream in=source.open(); FileOutputStream out=new FileOutputStream(temp)){
                if(in==null)throw new IOException("Cannot read tokenizer.json");
                byte[] hash=LabRead.digest(in,size,progress,out);
                if(!sha.equalsIgnoreCase(hex(hash)))throw new IOException("Tokenizer checksum failed");
                out.getFD().sync();
            }
            Files.move(temp.toPath(),dest.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp.toPath()); }
    }
}

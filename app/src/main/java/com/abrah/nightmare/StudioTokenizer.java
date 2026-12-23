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
    static void ensure(File dest,long size,String sha,Source source,LabRead.Progress progress) throws Exception {
        if(!dest.getName().equals("tokenizer.json") || size<1 || size>32L*1024*1024)
            throw new IOException("Invalid tokenizer manifest");
        if(!Files.isSymbolicLink(dest.toPath()) && dest.isFile() && dest.length()==size){
            try(InputStream in=new FileInputStream(dest)){
                if(sha.equalsIgnoreCase(hex(LabRead.digest(in,size,progress)))) return;
            }
        }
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

package com.abrah.nightmare;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
class PocketChatNative {
    private final ByteArrayOutputStream buf=new ByteArrayOutputStream();
    native int generate(int fd,byte[] prompt,int context,int threads,float temp);
    boolean receive(byte[] text){buf.writeBytes(text);return buf.size()<256;}
    public static void main(String[] args){
        System.load(args[0]);
        var chat=new PocketChatNative();
        var prompt="<|im_start|>system\nReply concisely.<|im_end|>\n<|im_start|>user\nWhat is 2+3? Answer with only one digit.<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n";
        int status=chat.generate(0,prompt.getBytes(StandardCharsets.UTF_8),1024,4,0f);
        String reply=chat.buf.toString(StandardCharsets.UTF_8).trim();
        if(status!=0 || !reply.equals("5"))throw new AssertionError(status+" reply: "+reply);
        System.out.println("PASS local model load, prompt, token stream and end of turn");
    }
}


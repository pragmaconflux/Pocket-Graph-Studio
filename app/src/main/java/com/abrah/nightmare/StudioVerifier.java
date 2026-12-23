package com.abrah.nightmare;

import android.app.Service;
import android.content.*;
import android.os.*;
import java.io.*;
import java.util.concurrent.*;

/** A verifier failure or native abort must not take down the workflow editor.
 * Only an open, read-only handle goes through Binder, never model bytes. */
public final class StudioVerifier extends Service {
    private static final int BEGIN=1, PROGRESS=2, OK=3, FAIL=4, CANCEL=5;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile Messenger cancelled;
    private final Messenger inbox = new Messenger(new Handler(Looper.getMainLooper(), request -> {
        if(request.what==CANCEL) { cancelled=request.replyTo; return true; }
        if(request.what!=BEGIN) return false;
        final Messenger reply=request.replyTo;
        final Bundle data=request.getData();
        worker.execute(()->read(data,reply));
        return true;
    }));
    @Override public IBinder onBind(Intent intent){ return inbox.getBinder(); }
    @Override public void onDestroy(){ worker.shutdownNow(); super.onDestroy(); }
    private void read(Bundle data,Messenger reply) {
        try {
            ParcelFileDescriptor fd=data.getParcelable("fd");
            if(fd==null)throw new IOException("Missing model handle");
            try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(fd)){
                long[] last={0};
                byte[] digest=LabRead.digest(in,data.getLong("length"),offset->{
                    if(reply.equals(cancelled)||Thread.currentThread().isInterrupted())throw new CancellationException();
                    long now=SystemClock.elapsedRealtime();
                    if(now-last[0]>=350) {
                        last[0]=now;
                        Message tick=Message.obtain(null,PROGRESS);
                        tick.getData().putLong("offset",offset);
                        try {reply.send(tick);} catch(RemoteException gone){throw new CancellationException();}
                    }
                });
                Message done=Message.obtain(null,OK);
                done.getData().putByteArray("digest",digest);
                reply.send(done);
            }
        } catch(Exception|LinkageError|OutOfMemoryError problem){
            Message failed=Message.obtain(null,FAIL);
            failed.getData().putString("reason",problem.getClass().getSimpleName()+" while reading model");
            try {reply.send(failed);}catch(RemoteException ignored){}
        }
    }

    static byte[] verify(Context context,ParcelFileDescriptor file,long length,LabRead.Progress progress) throws Exception {
        LinkedBlockingQueue<Message> events=new LinkedBlockingQueue<>();
        Messenger reply=new Messenger(new Handler(Looper.getMainLooper(),m->{
            events.offer(Message.obtain(m));
            return true;
        }));
        ServiceConnection connection=new ServiceConnection(){
            public void onServiceConnected(ComponentName name,IBinder binder){
                events.offer(Message.obtain(null,BEGIN,new Messenger(binder)));
            }
            public void onServiceDisconnected(ComponentName name){events.offer(Message.obtain(null,FAIL));}
            public void onBindingDied(ComponentName name){onServiceDisconnected(name);}
            public void onNullBinding(ComponentName name){onServiceDisconnected(name);}
        };
        if(!context.bindService(new Intent(context,StudioVerifier.class),connection,Context.BIND_AUTO_CREATE))
            throw new IOException("Cannot start model verifier");
        Messenger reader=null;
        long offset=0;
        long deadline=SystemClock.elapsedRealtime()+30000;
        try{
            while(true){
                Message event=events.poll(500,TimeUnit.MILLISECONDS);
                if(event==null){
                    progress.on(offset);
                    if(SystemClock.elapsedRealtime()>deadline)throw new IOException("Reader timed out at byte "+offset);
                    continue;
                }
                switch(event.what){
                    case BEGIN:
                        if(reader!=null)throw new IOException("Model verifier restarted");
                        reader=(Messenger)event.obj;
                        Message start=Message.obtain(null,BEGIN);
                        start.replyTo=reply;
                        start.getData().putParcelable("fd",file);
                        start.getData().putLong("length",length);
                        reader.send(start);
                        break;
                    case PROGRESS:
                        offset=event.getData().getLong("offset");
                        progress.on(offset);
                        deadline=SystemClock.elapsedRealtime()+30000;
                        break;
                    case OK:
                        reader=null;
                        progress.on(length);
                        return event.getData().getByteArray("digest");
                    default:
                        throw new IOException(event.getData().getString("reason","Reader stopped")+" at byte "+offset+
                            ". Retry from local storage or use a private copy.");
                }
            }
        }finally{
            if(reader!=null)try{
                Message stop=Message.obtain(null,CANCEL);stop.replyTo=reply;reader.send(stop);
            }catch(RemoteException ignored){}
            context.unbindService(connection);
        }
    }
}

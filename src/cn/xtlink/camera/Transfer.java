package cn.xtlink.camera;

import java.io.*;
import java.net.SocketException;
import java.util.*;
import android.os.SystemClock;
import static cn.xtlink.camera.Diagnostics.Event.*;

/** One sequential read stream per camera. Progress and committed entries are delivered on the UI thread. */
final class Transfer implements Runnable {
    interface Listener {
        void progress(String text,int value);
        void stored(Photo p);
        void finished(Transfer task,Set<String> pending);
    }
    private final MainActivity a;
    private final MainActivity.Session session;
    private final PhotoCatalog catalog;
    private final List<Photo> files;
    private final Listener listener;
    volatile boolean stop;
    private int completed;
    private long total,started,elapsed;
    private boolean localCopy;
    boolean smaller,untracked,movies,pictures;
    String destination(){return movies?(pictures?"Pictures 和 Movies 下的 XTLink":"Movies/XTLink"):"Pictures/XTLink";}
    String error;
    private String lastPixels="";
    Transfer(MainActivity a,MainActivity.Session s,PhotoCatalog catalog,List<Photo> files,Listener listener){
        this.a=a;this.session=s;this.catalog=catalog;this.files=files;this.listener=listener;
    }
    String report(){
        String time=total>0 && elapsed>=200?String.format(Locale.CHINA,
                localCopy?"  ·  用时 %.1f 秒":"  ·  %.1f 秒  ·  %.1f MB/s",elapsed/1000d,1000d*total/1048576d/elapsed):"";
        return String.format(Locale.CHINA,"本次已存 %d "+(movies?"项":"张")+"  ·  %.1f MB",completed,total/1048576d)+lastPixels+time;
    }
    void start(){
        // A thumbnail read can stall on the camera worker. Commit the user's intent independently,
        // even if that worker is closed before the first original can be requested.
        XTLink app=(XTLink)a.getApplication();
        app.maintenance.execute(()->{
            untracked=!catalog.store.enqueue(catalog.source,files);
            session.ui(()->session.worker.execute(this));
        });
    }
    @Override public void run(){
        started=SystemClock.elapsedRealtime();
        for(Photo p:files){
            if(session.stopped || stop)break;
            if(catalog.saved.containsKey(p))continue;
            try{
                transfer(p);
            }catch(SocketException | EOFException e){
                String msg="本次已存 "+completed+" 张。"+MainActivity.message(e);
                session.ui(()->{a.diag.problem(SAVE_FAIL,e);a.end(msg,true);});return;
            }catch(IOException | RuntimeException e){
                if(!session.stopped)a.diag.problem(SAVE_FAIL,e);
                error=p.name+" · "+MainActivity.message(e);break;
            }
        }
        if(session.stopped)return;
        elapsed=SystemClock.elapsedRealtime()-started;
        if(smaller)a.diag.mark(SMALL_IMAGE);
        if(error==null)a.diag.mark(stop?SAVE_STOP:SAVE_OK);
        Set<String> pending=catalog.store.pending(catalog.source);
        session.ui(()->listener.finished(this,pending));
    }
    private void transfer(Photo p)throws IOException{
        int index=completed;
        long before=total;
        long[] last={0};
        File original=session.preview.original(p);
        if(original!=null)localCopy=true;
        String name=(index+1)+" / "+files.size()+"    "+p.name;
        session.ui(()->listener.progress(name,1000*index/files.size()));
        Album.Receipt receipt=Album.save(a.getContentResolver(),session.camera,p,original,catalog.store,count->{
            if(session.stopped || Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            long now=SystemClock.elapsedRealtime();
            if(now-last[0]<120)return;
            last[0]=now;
            double partial=p.size>0?Math.min(1,(double)count/p.size):0;
            String text=String.format(Locale.CHINA,"%d / %d    %.1f MB    %.1f MB/s",index+1,files.size(),
                    count/1048576d,(before+count)*1000d/(1048576d*Math.max(1,now-started)));
            int value=(int)(1000*(index+partial)/files.size());
            session.ui(()->listener.progress(text,value));
        });
        catalog.imported(p,receipt.uri);
        session.preview.discard(p);
        if(!receipt.recorded)untracked=true;
        if(p.smaller())smaller=true;
        if(files.size()==1 && p.actualWidth>0)lastPixels="  ·  "+p.actualWidth+" × "+p.actualHeight;
        if(Album.video(p.name))movies=true;else pictures=true;
        completed++;total+=receipt.size;
        session.ui(()->listener.stored(p));
    }
}

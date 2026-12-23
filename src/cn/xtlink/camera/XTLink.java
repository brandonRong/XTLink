package cn.xtlink.camera;

import android.app.Application;
import android.content.Context;

/** One small local event journal shared by camera workers and the feedback screen. */
public final class XTLink extends Application {
    static final String VERSION="2.1";
    private Diagnostics journal;
    ImportStore imports;
    ThumbnailCache thumbs;
    final java.util.concurrent.ExecutorService maintenance=java.util.concurrent.Executors.newSingleThreadExecutor();
    static Diagnostics log(Context context){
        return ((XTLink)context.getApplicationContext()).journal;
    }

    @Override public void onTerminate(){
        // Simulated processes can terminate without killing the underlying JVM.
        maintenance.shutdownNow();
        if(imports!=null)imports.close();
        super.onTerminate();
    }
    @Override public void onCreate(){
        super.onCreate();
        journal=new Diagnostics(this);
        imports=new ImportStore(this,journal);
        thumbs=new ThumbnailCache(this);
        maintenance.execute(()->PhotoPreview.cleanup(this));
        Thread.UncaughtExceptionHandler system=Thread.getDefaultUncaughtExceptionHandler();
        if(system!=null)Thread.setDefaultUncaughtExceptionHandler((thread,error)->{
            try{
                if(!(error instanceof OutOfMemoryError))journal.problem(Diagnostics.Event.CRASH,error);
            }catch(Throwable ignored){
                // Diagnostics must not suppress the OS crash handler.
            }finally{
                system.uncaughtException(thread,error);
            }
        });
    }
}

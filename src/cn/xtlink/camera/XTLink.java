package cn.xtlink.camera;

import android.app.Application;
import android.content.Context;

/** One small local event journal shared by camera workers and the feedback screen. */
public final class XTLink extends Application {
    private Diagnostics journal;
    static Diagnostics log(Context context){
        return ((XTLink)context.getApplicationContext()).journal;
    }

    @Override public void onCreate(){
        super.onCreate();
        journal=new Diagnostics(this);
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

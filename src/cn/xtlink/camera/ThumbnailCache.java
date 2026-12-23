package cn.xtlink.camera;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.*;
import java.util.*;

/** Private, disposable thumbnails. Disk access is restricted to workers. */
final class ThumbnailCache {
    private static final long MAX=64L*1024*1024;
    private static final int LIMIT=2048;
    private final File directory;
    private long bytes=-1;
    private int files;
    ThumbnailCache(Context app){directory=new File(app.getCacheDir(),"thumbs-v1");}

    static Bitmap decode(byte[] data){
        if(data==null || data.length==0)return null;
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(data,0,data.length,opts);
        if(opts.outHeight<=0 || opts.outWidth<=0)return null;
        opts.inJustDecodeBounds=false;opts.inSampleSize=1;
        while(Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>480)opts.inSampleSize*=2;
        opts.inPreferredConfig=Bitmap.Config.RGB_565;
        return BitmapFactory.decodeByteArray(data,0,data.length,opts);
    }

    synchronized Bitmap load(String key){
        if(key==null)return null;
        File f=new File(directory,key);
        long length=f.length();
        if(length<=0 || length>1024*1024)return null;
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(f)))){
            byte[] data=new byte[(int)length];
            in.readFully(data);
            if(data.length>=4 && data[data.length-2]==(byte)255 && data[data.length-1]==(byte)217){
                Bitmap b=decode(data);
                if(b!=null){f.setLastModified(System.currentTimeMillis());return b;}
            }
        }catch(IOException | RuntimeException unavailable){/* The system may evict a cache entry. */}
        remove(f);
        return null;
    }

    synchronized void put(String key,Bitmap bitmap){
        if(key==null || bitmap==null || (!directory.isDirectory() && !directory.mkdirs()))return;
        File entry=new File(directory,key),tmp=new File(directory,"pending");
        try{
            if(bytes<0)measure();
            // Re-encode the sampled bitmap only. Never cache camera EXIF or the full file here.
            try(OutputStream out=new BufferedOutputStream(new FileOutputStream(tmp))){
                if(!bitmap.compress(Bitmap.CompressFormat.JPEG,88,out))return;
            }
            long length=tmp.length();
            if(length<4 || length>1024*1024)return;
            if(entry.exists())remove(entry);
            if(!tmp.renameTo(entry))return;
            bytes+=length;files++;
            if(bytes>MAX || files>LIMIT){
                File[] entries=measure();
                Arrays.sort(entries,Comparator.comparingLong(File::lastModified));
                for(File f:entries){
                    if(bytes<=MAX*9/10 && files<=LIMIT*9/10)break;
                    remove(f);
                }
            }
        }catch(IOException | RuntimeException unavailable){bytes=-1;}
        finally{if(tmp.exists())tmp.delete();}
    }

    private void remove(File file){
        long size=file.length();
        if(file.delete() && bytes>=0){bytes=Math.max(0,bytes-size);files=Math.max(0,files-1);}
    }
    private File[] measure(){
        File[] entries=directory.listFiles();
        if(entries==null)entries=new File[0];
        files=entries.length;bytes=0;
        for(File f:entries)bytes+=f.length();
        return entries;
    }
    synchronized long size(){measure();return bytes;}
    synchronized boolean clear(){
        for(File f:measure())remove(f);
        return measure().length==0;
    }
}

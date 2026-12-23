package cn.xtlink.camera;

import android.content.Context;
import android.graphics.Bitmap;
import java.io.*;
import java.util.*;

/** A small ordered index of cached thumbnails. It is never a source of selection or receipt data. */
final class DirectoryCache {
    private static final int LIMIT=48, MAX_INDEXES=12;
    private final File directory;
    private final PhotoCatalog catalog;
    private File index;
    private final String[] keys=new String[LIMIT];
    DirectoryCache(Context app,PhotoCatalog catalog){
        directory=dir(app);this.catalog=catalog;
    }
    private static File dir(Context c){return new File(c.getCacheDir(),"cover-v2");}
    static boolean clear(Context app){
        File[] files=dir(app).listFiles();
        if(files==null)return true;
        boolean ok=true;
        for(File f:files)if(f.getName().matches("[a-f0-9]{64}") && !f.delete())ok=false;
        return ok;
    }
    private void open(Photo first)throws IOException{
        if(!directory.isDirectory() && !directory.mkdirs())return;
        StringBuilder fingerprint=new StringBuilder(catalog.source).append('/').append(first.key)
                .append('/').append(catalog.all.size());
        for(int i=0;i<Math.min(LIMIT,catalog.all.size());i++)
            fingerprint.append('/').append(catalog.all.get(i).id);
        File[] existing=directory.listFiles();
        index=new File(directory,Photo.digest(fingerprint.toString()));
        if(existing!=null && existing.length>=MAX_INDEXES && !index.exists()){
            Arrays.sort(existing,Comparator.comparingLong(File::lastModified));
            for(int i=0;i<=existing.length-MAX_INDEXES;i++)existing[i].delete();
        }
        if(index.length()!=LIMIT*64)return;
        try(DataInputStream input=new DataInputStream(new FileInputStream(index))){
            byte[] bytes=new byte[64];
            for(int i=0;i<LIMIT;i++){
                input.readFully(bytes);
                if(bytes[0]==0)continue;
                String key=new String(bytes,java.nio.charset.StandardCharsets.US_ASCII);
                if(key.matches("[a-f0-9]{64}"))keys[i]=key;
            }
        }
    }
    Map<Photo,Bitmap> update(Photo p,ThumbnailCache disk,int visible)throws IOException{
        List<Photo> all=catalog.all;
        if(p.key==null || all.isEmpty())return null;
        int i=0;
        while(i<Math.min(LIMIT,all.size()) && all.get(i)!=p)i++;
        if(i>=LIMIT || i==all.size())return null;
        Map<Photo,Bitmap> warm=null;
        if(i==0 && index==null){
            open(p);
            if(index!=null && p.key.equals(keys[0])){
                warm=new LinkedHashMap<>();
                // Never occupy an unbounded number of decoded images on a large screen.
                int n=Math.min(Math.min(visible,all.size()),24);
                for(int j=1;j<n;j++)if(keys[j]!=null && !catalog.ready.contains(all.get(j))){
                    Bitmap bmp=disk.load(keys[j]);
                    if(bmp!=null)warm.put(all.get(j),bmp);
                }
            }
        }
        if(index!=null && !p.key.equals(keys[i])){
            try(RandomAccessFile file=new RandomAccessFile(index,"rw")){
                file.setLength(LIMIT*64);file.seek(i*64L);file.writeBytes(p.key);
            }
            keys[i]=p.key;
        }
        return warm;
    }
}

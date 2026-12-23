package cn.xtlink.camera;

import android.content.*;
import android.net.Uri;
import android.provider.MediaStore;
import java.io.*;
import java.util.Locale;

/** Publishes completed files only. Does not require broad storage permissions. */
final class Album {
    interface Progress { void bytes(long count) throws IOException; }
    static boolean raw(String name){return name.toLowerCase(Locale.ROOT).endsWith(".raf");}
    static boolean image(String name){
        String lower=name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || raw(name);
    }
    static final class Receipt {
        final Uri uri;
        final long size;
        final boolean recorded;
        Receipt(Uri uri,long size,boolean recorded){this.uri=uri;this.size=size;this.recorded=recorded;}
    }
    static long write(OutputStream file,Camera camera,Photo p,File original,Progress progress)throws IOException{
        try(CheckedPhoto sink=new CheckedPhoto(new BufferedOutputStream(file,131072),progress::bytes)){
            if(original==null)camera.download(p,sink);
            else try(InputStream in=new FileInputStream(original)){
                byte[] block=new byte[131072];int n;
                while((n=in.read(block))!=-1)sink.write(block,0,n);
            }
            sink.finish(p.size,raw(p.name));
            p.actualWidth=sink.width();p.actualHeight=sink.height();
            p.size=sink.bytes();
            return sink.bytes();
        }
    }
    static Receipt save(ContentResolver resolver,Camera camera,Photo p,File original,ImportStore history,Progress progress) throws IOException {
        if (!image(p.name)) throw new IOException("请选择 JPEG 或 RAF 照片");
        ContentValues values=new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME,p.name.replaceAll("[^a-zA-Z0-9_.-]","_"));
        values.put(MediaStore.Images.Media.MIME_TYPE,raw(p.name)?"image/x-fuji-raf":"image/jpeg");
        values.put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/XTLink");
        if(p.time>0)values.put(MediaStore.Images.Media.DATE_TAKEN,p.time);
        values.put(MediaStore.Images.Media.IS_PENDING,1);
        Uri uri=resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),values);
        if(uri==null)throw new IOException("无法在系统相册中创建文件");
        boolean visible=false;
        try {
            OutputStream file=resolver.openOutputStream(uri,"w");
            if(file==null)throw new IOException("无法写入手机，请检查存储空间");
            long bytes=write(file,camera,p,original,progress);
            history.receipt(p,uri,bytes,false);
            values.clear();values.put(MediaStore.Images.Media.IS_PENDING,0);
            if(resolver.update(uri,values,null,null)!=1)throw new IOException("无法将照片加入系统相册");
            visible=true;
            return new Receipt(uri,bytes,history.receipt(p,uri,bytes,true));
        } finally {
            if(!visible)resolver.delete(uri,null,null);
        }
    }
}

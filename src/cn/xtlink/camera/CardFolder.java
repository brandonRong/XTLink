package cn.xtlink.camera;

import android.content.ContentResolver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.ParcelFileDescriptor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.util.Size;
import java.io.*;
import java.util.*;

/** Read-only source for Android-mounted SD cards, using a single picker grant. */
final class CardFolder implements Camera {
    private final ContentResolver resolver;
    private final Uri root;
    private final CancellationSignal cancelled=new CancellationSignal();
    private List<Uri> files=new ArrayList<>();
    private static final String[] COLS={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE,Document.COLUMN_LAST_MODIFIED};
    CardFolder(ContentResolver resolver,Uri root){this.resolver=resolver;this.root=root;}
    @Override public void open(Status status){status.show("正在读取所选照片文件夹");}
    @Override public String source(){return Photo.digest("card:"+root);}
    @Override public List<Photo> list()throws IOException{
        List<Uri> updated=new ArrayList<>();
        List<Photo> photos=new ArrayList<>();
        Queue<String> pending=new ArrayDeque<>();
        Set<String> seen=new HashSet<>();
        pending.add(DocumentsContract.getTreeDocumentId(root));
        while(!pending.isEmpty()){
            cancelled.throwIfCanceled();
            String id=pending.remove();
            if(!seen.add(id))continue;
            if(seen.size()>4096 || photos.size()>200000)throw new IOException("文件夹过大，请直接选择一个照片子目录");
            Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(root,id);
            try(Cursor c=resolver.query(children,COLS,null,null,null,cancelled)){
                if(c==null)throw new IOException("无法读取所选目录");
                while(c.moveToNext()){
                    String child=c.getString(0), name=c.getString(1);
                    if(name==null || child==null)continue;
                    if(Document.MIME_TYPE_DIR.equals(c.getString(2))){pending.add(child);continue;}
                    if(!Album.supported(name))continue;
                    Photo p=new Photo(updated.size());p.name=name;p.size=c.getLong(3);p.time=c.getLong(4);
                    p.document=child;
                    updated.add(DocumentsContract.buildDocumentUriUsingTree(root,child));
                    photos.add(p);
                }
            }
        }
        photos.sort((a,b)->a.time!=b.time?Long.compare(b.time,a.time):b.name.compareToIgnoreCase(a.name));
        files=updated;
        return photos;
    }
    @Override public void inspect(Photo p){}
    @Override public byte[] thumbnail(Photo p)throws IOException{
        Uri uri=files.get(p.id);
        Bitmap bmp=null;
        try {bmp=resolver.loadThumbnail(uri,new Size(420,420),cancelled);}
        catch(IOException | UnsupportedOperationException | IllegalArgumentException noPreview){
            // Some file providers offer no thumbnail service.
        }
        if(bmp==null && Album.jpeg(p.name)){
            // A documents provider can return a pipe. Reopen it after reading the bounds.
            BitmapFactory.Options opts=new BitmapFactory.Options();
            opts.inJustDecodeBounds=true;
            sample(uri,opts);
            if(opts.outWidth<=0 || opts.outHeight<=0)return null;
            opts.inSampleSize=1;
            while(Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>480)opts.inSampleSize*=2;
            opts.inJustDecodeBounds=false;
            bmp=sample(uri,opts);
        }
        if(bmp==null)return null;
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try{bmp.compress(Bitmap.CompressFormat.JPEG,90,out);return out.toByteArray();}
        finally {bmp.recycle();}
    }
    private Bitmap sample(Uri uri,BitmapFactory.Options opts)throws IOException{
        ParcelFileDescriptor fd=resolver.openFileDescriptor(uri,"r",cancelled);
        if(fd==null)return null;
        try(InputStream stream=new ParcelFileDescriptor.AutoCloseInputStream(fd)){
            return BitmapFactory.decodeStream(stream,null,opts);
        }
    }
    @Override public byte[] header(Photo p,int maximum)throws IOException{
        try(InputStream in=resolver.openInputStream(files.get(p.id))){
            if(in==null)return null;
            byte[] buf=new byte[maximum];int at=0;
            while(at<maximum){
                cancelled.throwIfCanceled();
                int n=in.read(buf,at,maximum-at);if(n<=0)break;at+=n;
            }
            return at==maximum?buf:Arrays.copyOf(buf,at);
        }
    }
    @Override public void download(Photo p,OutputStream out)throws IOException{
        try(InputStream in=resolver.openInputStream(files.get(p.id))){
            if(in==null)throw new IOException("请确认读卡器仍连接");
            byte[] buffer=new byte[131072];int n;
            while((n=in.read(buffer))!=-1){cancelled.throwIfCanceled();out.write(buffer,0,n);}
        }
    }
    @Override public void close(){cancelled.cancel();}
}

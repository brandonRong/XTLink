package cn.xtlink.camera;

import android.content.*;
import android.graphics.*;
import android.media.ExifInterface;
import android.net.Uri;
import android.view.*;
import android.widget.ImageView;
import java.io.*;
import java.util.*;

/** One verified temporary JPEG may be reused for a save in the same connection. */
final class PhotoPreview {
    private final File dir;
    private File file;
    private Photo photo;
    private boolean closed;
    PhotoPreview(Context context){dir=new File(context.getCacheDir(),"detail");}

    // Runs once at app startup, before any detail request can create a file.
    static void cleanup(Context context){
        File dir=new File(context.getCacheDir(),"detail");
        File[] old=dir.listFiles();
        if(old!=null)for(File f:old)if(f.getName().startsWith("view-") && f.getName().endsWith(".jpg"))f.delete();
    }
    synchronized File original(Photo p){
        return !closed && photo==p && file!=null && file.isFile() && file.length()==p.size?file:null;
    }
    synchronized void discard(Photo p){
        if(p!=null && p!=photo)return;
        if(file!=null)file.delete();
        file=null;photo=null;
    }
    synchronized void close(){closed=true;discard(null);}

    private File download(Camera camera,Photo p,Album.Progress progress)throws IOException{
        File current=original(p);
        if(current!=null)return current;
        discard(null);
        if(!dir.isDirectory() && !dir.mkdirs())throw new IOException("无法建立临时预览，请检查可用空间");
        File tmp=File.createTempFile("view-",".jpg",dir);
        boolean keep=false;
        try{
            Album.write(new FileOutputStream(tmp),camera,p,null,progress);
            synchronized(this){
                if(closed)throw new InterruptedIOException();
                photo=p;file=tmp;keep=true;
            }
            return tmp;
        }finally{if(!keep)tmp.delete();}
    }

    static final class Detail {
        final Bitmap image;
        final String caption;
        Detail(Bitmap image,String caption){this.image=image;this.caption=caption;}
    }
    Detail load(ContentResolver resolver,Camera camera,Photo p,Uri local,Album.Progress progress)throws IOException{
        File original=local==null?download(camera,p,progress):null;
        String extra="";int orientation=ExifInterface.ORIENTATION_NORMAL;
        try(InputStream in=open(resolver,local,original)){
            ExifInterface exif=new ExifInterface(in);
            extra=settings(exif);
            orientation=exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL);
        }catch(IOException | RuntimeException ignored){/* Valid JPEG files need not contain EXIF. */}
        // Decode from streams, including providers whose file descriptors cannot be seeked.
        BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;
        try(InputStream in=open(resolver,local,original)){BitmapFactory.decodeStream(in,null,opts);}
        int w=opts.outWidth,h=opts.outHeight;
        if(w<=0 || h<=0)throw new IOException("未读到 JPEG 尺寸");
        long pixels=Math.max(1024L*1024,Math.min(8L*1024*1024,Runtime.getRuntime().maxMemory()/36));
        int sample=1;
        while(Math.max(w,h)/sample>3456 || (long)w*h/sample/sample>pixels)sample*=2;
        opts.inJustDecodeBounds=false;opts.inSampleSize=sample;
        Bitmap image;
        try(InputStream in=open(resolver,local,original)){image=BitmapFactory.decodeStream(in,null,opts);}
        if(image==null)throw new IOException("未能解码 JPEG");
        String size=w+" × "+h+(local==null?"  ·  可直接保存":"  ·  手机相册");
        if(p.smaller())size+="\n小于相机目录尺寸，请检查机身缩图设置";
        return new Detail(orient(image,orientation),size+extra);
    }
    private static InputStream open(ContentResolver resolver,Uri local,File original)throws IOException{
        InputStream stream=local==null?new FileInputStream(original):resolver.openInputStream(local);
        if(stream==null)throw new IOException("无法读取预览文件");
        return new BufferedInputStream(stream,65536);
    }
    private static Bitmap orient(Bitmap image,int rotation){
        Matrix m=new Matrix();
        switch(rotation){
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:m.setScale(-1,1);break;
            case ExifInterface.ORIENTATION_ROTATE_180:m.setRotate(180);break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:m.setScale(1,-1);break;
            case ExifInterface.ORIENTATION_TRANSPOSE:m.setRotate(90);m.postScale(-1,1);break;
            case ExifInterface.ORIENTATION_ROTATE_90:m.setRotate(90);break;
            case ExifInterface.ORIENTATION_TRANSVERSE:m.setRotate(270);m.postScale(-1,1);break;
            case ExifInterface.ORIENTATION_ROTATE_270:m.setRotate(270);break;
            default:return image;
        }
        Bitmap result=Bitmap.createBitmap(image,0,0,image.getWidth(),image.getHeight(),m,true);
        if(result!=image)image.recycle();
        return result;
    }
    private static String settings(ExifInterface exif){
        List<String> fields=new ArrayList<>();
        double focal=exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH,0);
        double f=exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER,0);
        double t=exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME,0);
        int iso=exif.getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS,0);
        if(focal>0)fields.add(Math.round(focal)+" mm");
        if(f>0)fields.add(String.format(Locale.US,"f/%.1f",f));
        if(t>0)fields.add(t<0.5?"1/"+Math.round(1/t)+" s":String.format(Locale.US,"%.1f s",t));
        if(iso>0)fields.add("ISO "+iso);
        return fields.isEmpty()?"":"\n"+String.join("   ",fields);
    }

    /** Matrix coordinates are view pixels; translation is clamped at each edge. */
    static final class Zoom extends ImageView {
        private final Matrix transform=new Matrix();
        private final GestureDetector taps;
        private final ScaleGestureDetector pinch;
        private float zoom=1,x,y;
        private Bitmap image;
        Zoom(Context c){
            super(c);setScaleType(ScaleType.MATRIX);setBackgroundColor(0xff0b1614);
            setContentDescription("照片预览，双击或双指缩放，放大后拖动查看");
            pinch=new ScaleGestureDetector(c,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
                @Override public boolean onScale(ScaleGestureDetector d){
                    scale(zoom*d.getScaleFactor(),d.getFocusX(),d.getFocusY());return true;
                }
            });
            pinch.setQuickScaleEnabled(false);
            taps=new GestureDetector(c,new GestureDetector.SimpleOnGestureListener(){
                @Override public boolean onDown(MotionEvent e){return true;}
                @Override public boolean onDoubleTap(MotionEvent e){
                    scale(zoom>1.05f?1:2.5f,e.getX(),e.getY());return true;
                }
                @Override public boolean onScroll(MotionEvent from,MotionEvent to,float dx,float dy){
                    if(zoom<=1 || pinch.isInProgress() || to.getPointerCount()>1)return false;
                    x-=dx;y-=dy;place();return true;
                }
            });
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            if(image==null)return false;
            pinch.onTouchEvent(e);taps.onTouchEvent(e);return true;
        }
        void show(Bitmap bitmap){
            image=bitmap;setImageBitmap(bitmap);zoom=1;x=y=0;place();
        }
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            super.onSizeChanged(w,h,oldW,oldH);place();
        }
        private void scale(float next,float fx,float fy){
            float ratio=Math.max(1,Math.min(6,next))/zoom;
            x=x*ratio+(fx-getWidth()/2f)*(1-ratio);
            y=y*ratio+(fy-getHeight()/2f)*(1-ratio);
            zoom*=ratio;place();
        }
        private static float within(float n,float range){return Math.max(-range,Math.min(range,n));}
        private void place(){
            if(image==null || getWidth()==0 || getHeight()==0)return;
            float w=getDrawable().getIntrinsicWidth(),h=getDrawable().getIntrinsicHeight();
            float fit=Math.min(getWidth()/w,getHeight()/h)*zoom;
            float dx=(getWidth()-fit*w)/2f,dy=(getHeight()-fit*h)/2f;
            x=within(x,Math.max(0,-dx));y=within(y,Math.max(0,-dy));
            transform.setScale(fit,fit);transform.postTranslate(dx+x,dy+y);setImageMatrix(transform);
        }
    }
}

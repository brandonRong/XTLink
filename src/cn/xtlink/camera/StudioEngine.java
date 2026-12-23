package cn.xtlink.camera;

import android.content.*;
import android.graphics.*;
import android.media.ExifInterface;
import android.net.Uri;
import android.provider.MediaStore;
import android.text.*;
import java.io.*;
import java.util.*;

/** sRGB JPEG copies. Sources are always opened in read-only mode. No EXIF or location is copied. */
final class StudioEngine {
    static final String DESTINATION="Pictures/XTLink/Studio";
    static final String[] BORDERS={"无框","白框","黑框","胶片","留白"};
    static final int[] EDGES={6240,3840,2048};
    static final class Recipe {
        final int frame,strength,edge;
        final CubeLut lut;
        final boolean details,date;
        final String signature;
        Recipe(int frame,CubeLut lut,int strength,boolean details,boolean date,String signature,int edge){
            this.frame=frame;this.lut=lut;this.strength=strength;this.details=details;this.date=date;
            this.signature=clean(signature);this.edge=edge;
        }
    }
    interface Abort {boolean now();}
    static final class Source {
        final Bitmap bitmap;
        final String model,lens,settings,date;
        final int longEdge;
        Source(Bitmap b,ExifInterface meta,int longEdge){
            bitmap=b;this.longEdge=longEdge;
            String make=tag(meta,ExifInterface.TAG_MAKE);
            String camera=tag(meta,ExifInterface.TAG_MODEL);
            model=make.isEmpty() || camera.toUpperCase(Locale.ROOT).startsWith(make.toUpperCase(Locale.ROOT))?
                    camera:(make+" "+camera).trim();
            lens=tag(meta,"LensModel");
            String at=tag(meta,ExifInterface.TAG_DATETIME_ORIGINAL);
            if(at.isEmpty())at=tag(meta,ExifInterface.TAG_DATETIME);
            date=at.matches("[12][0-9]{3}:[01][0-9]:[0-3][0-9].*")?at.substring(0,10).replace(':','.'):"";
            settings=meta==null?"":PhotoPreview.settings(meta).trim();
        }
        void release(){bitmap.recycle();}
        String caption(){
            List<String> parts=new ArrayList<>();
            if(!model.isEmpty())parts.add(model);
            if(!settings.isEmpty())parts.add(settings);
            return parts.isEmpty()?"此照片没有可显示的拍摄参数":String.join("   ·   ",parts);
        }
    }
    private static String clean(String raw){
        if(raw==null)return "";
        return raw.substring(0,Math.min(raw.length(),100)).replaceAll("\\p{C}","").trim();
    }
    private static String tag(ExifInterface e,String field){return e==null?"":clean(e.getAttribute(field));}
    private static InputStream open(ContentResolver cr,Uri uri)throws IOException{
        if(!"content".equals(uri.getScheme()))throw new IOException("请选择手机中的 JPEG");
        InputStream s=cr.openInputStream(uri);
        if(s==null)throw new IOException("照片无法打开，请重新选择");
        return new BufferedInputStream(s,65536);
    }
    static Source read(ContentResolver cr,Uri uri,int edge)throws IOException{
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inJustDecodeBounds=true;
        try(InputStream s=open(cr,uri)){BitmapFactory.decodeStream(s,null,opts);}
        int w=opts.outWidth,h=opts.outHeight;
        if(!"image/jpeg".equals(opts.outMimeType) || w<16 || h<16 || w>32768 || h>32768 ||
                (long)w*h>160000000L)throw new IOException("请选择有效的 JPEG 照片");
        ExifInterface meta=null;
        int rotation=1;
        try(InputStream s=open(cr,uri)){
            meta=new ExifInterface(s);
            rotation=meta.getAttributeInt(ExifInterface.TAG_ORIENTATION,1);
        }catch(IOException | RuntimeException ignored){meta=null;}
        int sample=1;
        int longest=Math.max(w,h);
        while(longest/(sample*2)>=edge)sample*=2;
        // Reserve a third of the heap for UI, previews and other work. The 12-byte
        // estimate covers the source, rotation or framed result and encoder overhead.
        // A 512 MiB heap can retain all 6240 x 4160 pixels of an X-T3 JPEG.
        long limit=Math.min(380L<<20,Runtime.getRuntime().maxMemory()*2/3);
        while((long)w*h/(sample*sample)>limit/12)sample*=2;
        opts.inSampleSize=sample;opts.inJustDecodeBounds=false;opts.inScaled=false;
        opts.inPreferredConfig=Bitmap.Config.ARGB_8888;
        opts.inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB);
        Bitmap bitmap;
        try(InputStream s=open(cr,uri)){bitmap=BitmapFactory.decodeStream(s,null,opts);}
        if(bitmap==null)throw new IOException("不能解码这张 JPEG");
        return new Source(PhotoPreview.orient(bitmap,rotation),meta,longest);
    }
    /** Fit rather than crop. Process only the photo rectangle so whites and blacks of the mat stay neutral. */
    static Bitmap render(Source input,Recipe recipe,int edge,int number,Abort abort)throws IOException{
        int sw=input.bitmap.getWidth(),sh=input.bitmap.getHeight();
        float scale=Math.min(1f,edge/(float)Math.max(sw,sh));
        int w=Math.max(1,Math.round(sw*scale)),h=Math.max(1,Math.round(sh*scale));
        int style=recipe.frame;
        boolean film=style==3,white=style==1 || style==4;
        boolean annotation=recipe.details && (!input.settings.isEmpty() || !input.model.isEmpty() || !input.lens.isEmpty())
                || !recipe.signature.isEmpty() || recipe.details && recipe.date && !input.date.isEmpty();
        float unit=Math.min(w,h*1.8f);
        int side=Math.round(unit*(film?.070f:style==4?.057f:style==0?0:.036f));
        int top=film?Math.round(unit*.040f):side;
        int bottom=style==0?0:style==4?Math.round(unit*.21f):
                annotation?Math.round(unit*.139f):top;
        Bitmap output=Bitmap.createBitmap(w+side*2,h+top+bottom,Bitmap.Config.ARGB_8888);
        boolean completed=false;
        try{
            Canvas c=new Canvas(output);
            c.drawColor(white?style==4?0xfffcf8ef:Color.WHITE:0xff151815);
            Rect picture=new Rect(side,top,side+w,top+h);
            Paint p=new Paint(Paint.FILTER_BITMAP_FLAG|Paint.ANTI_ALIAS_FLAG);
            c.drawBitmap(input.bitmap,null,picture,p);
            if(recipe.lut!=null && recipe.strength>0){
                int[] scan=new int[w*Math.min(h,24)];
                for(int y=0;y<h;y+=24){
                    if(abort.now())throw new InterruptedIOException();
                    int lines=Math.min(24,h-y);
                    output.getPixels(scan,0,w,side,top+y,w,lines);
                    recipe.lut.apply(scan,w*lines,recipe.strength);
                    output.setPixels(scan,0,w,side,top+y,w,lines);
                }
            }
            if(film)perforate(c,side,unit,number);
            if(annotation)stamp(c,picture,input,recipe,unit,white);
            if(abort.now())throw new InterruptedIOException();
            completed=true;return output;
        }finally{if(!completed)output.recycle();}
    }

    private static void perforate(Canvas c,int side,float unit,int number){
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(0xfff1ead7);
        float cx=side*.48f,rx=unit*.015f,ry=unit*.0105f;
        float span=c.getHeight()-.106f*unit;
        int n=Math.max(2,Math.round(span/(unit*.053f)));
        for(int i=0;i<n;i++){
            float y=unit*.026f+span*(i+.5f)/n;
            for(float x:new float[]{cx,c.getWidth()-cx})c.drawRoundRect(x-rx,y-ry,x+rx,y+ry,ry*.28f,ry*.28f,p);
        }
        p.setColor(0xffffbc61);p.setTypeface(Typeface.MONOSPACE);p.setTextSize(unit*.018f);
        c.drawText(String.format(Locale.ROOT,"%02d  A",number),side,unit*.027f,p);
        p.setTextAlign(Paint.Align.RIGHT);c.drawText("XT LINK    //    35",c.getWidth()-side,unit*.027f,p);
    }
    private static void label(Canvas c,String value,float x,float y,float max,float size,int color,
                              boolean bold,boolean right){
        if(value.isEmpty() || max<1)return;
        TextPaint p=new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(Math.max(1,size));p.setColor(color);
        p.setTypeface(bold?Typeface.create("sans-serif-medium",Typeface.BOLD):Typeface.SANS_SERIF);
        if(right)p.setTextAlign(Paint.Align.RIGHT);
        float measured=p.measureText(value);
        if(measured>max)p.setTextSize(Math.max(size*.72f,size*max/measured));
        c.drawText(TextUtils.ellipsize(value,p,max,TextUtils.TruncateAt.END).toString(),x,y,p);
    }
    private static void stamp(Canvas c,Rect r,Source input,Recipe recipe,float u,boolean white){
        boolean overlay=recipe.frame==0;
        int ink=white?0xff15221f:0xfffffdf8,sub=white?0xff56645e:0xffd6ddd8;
        float left=r.left,right=r.right;
        float base=r.bottom+u*(recipe.frame==4?.090f:.058f);
        if(overlay){
            Paint p=new Paint();
            p.setShader(new LinearGradient(0,r.bottom-.21f*u,0,r.bottom,0x00101e19,0xc0000000,Shader.TileMode.CLAMP));
            c.drawRect(r.left,r.bottom-.21f*u,r.right,r.bottom,p);
            left+=u*.037f;right-=u*.037f;base=r.bottom-u*.074f;
        }
        String primary=recipe.details?input.model:"",secondary=recipe.details?input.lens:"";
        String settings=recipe.details?input.settings:"";
        String day=recipe.details && recipe.date?input.date:"";
        if(!recipe.signature.isEmpty()){
            if(primary.isEmpty())primary=recipe.signature;
            else secondary=recipe.signature;
        }
        if(primary.isEmpty()){primary=settings;settings="";}
        if(primary.isEmpty()){primary=day;day="";}
        float width=right-left;
        boolean two=!day.isEmpty() || !settings.isEmpty();
        float part=two?width*.432f:width;
        boolean oneLine=secondary.isEmpty() && day.isEmpty();
        if(oneLine)base+=.016f*u;
        label(c,primary,left,base,part,.033f*u,ink,true,false);
        label(c,secondary,left,base+.039f*u,part,.022f*u,sub,false,false);
        label(c,settings,right,base,width*.54f,.027f*u,ink,true,true);
        label(c,day,right,base+.039f*u,width*.54f,.022f*u,sub,false,true);
    }

    static final class Copy{
        final int width,height;
        final boolean reduced;
        Copy(Bitmap b,boolean reduced){width=b.getWidth();height=b.getHeight();this.reduced=reduced;}
    }
    static Copy export(ContentResolver cr,Uri file,Recipe recipe,int number,String stamp,Abort abort)throws IOException{
        Source input=read(cr,file,recipe.edge);
        Bitmap rendered;
        boolean reduced=Math.max(input.bitmap.getWidth(),input.bitmap.getHeight())<Math.min(input.longEdge,recipe.edge);
        try{rendered=render(input,recipe,recipe.edge,number,abort);}
        finally{input.release();}
        try{
            publish(cr,rendered,String.format(Locale.ROOT,"XT_%s_%03d.jpg",stamp,number),abort);
            return new Copy(rendered,reduced);
        }finally{rendered.recycle();}
    }
    private static void publish(ContentResolver cr,Bitmap image,String name,Abort abort)throws IOException{
        ContentValues v=new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME,name);
        v.put(MediaStore.MediaColumns.MIME_TYPE,"image/jpeg");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH,DESTINATION);
        v.put(MediaStore.MediaColumns.IS_PENDING,1);
        Uri uri=cr.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),v);
        if(uri==null)throw new IOException("无法创建副本，请检查剩余空间");
        boolean done=false;
        try{
            OutputStream stream=cr.openOutputStream(uri,"w");
            if(stream==null)throw new IOException("无法打开输出文件");
            try(BufferedOutputStream buf=new BufferedOutputStream(stream,256*1024)){
                if(!image.compress(Bitmap.CompressFormat.JPEG,96,buf))throw new IOException("JPEG 编码失败");
            }
            if(abort.now())throw new InterruptedIOException();
            v.clear();v.put(MediaStore.MediaColumns.IS_PENDING,0);
            if(cr.update(uri,v,null,null)!=1)throw new IOException("无法将副本加入相册");
            done=true;
        }finally{if(!done)cr.delete(uri,null,null);}
    }
}

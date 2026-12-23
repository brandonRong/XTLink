package cn.xtlink.camera;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.io.*;
import java.nio.file.Files;
import org.junit.*;
import static org.junit.Assert.*;
import static cn.xtlink.camera.TestScreen.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,qualifiers="zh-rCN-w400dp-h880dp-576dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class StudioSmoke {
    static Uri image(int n){return Uri.parse("content://art/"+n);}
    static Uri target(int n){return Uri.parse("content://media/external_primary/images/media/"+n);}
    public static class Art extends TestScreen.Sink {
        final List<File> files=new ArrayList<>();
        @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
            assertEquals("r",mode);
            return ParcelFileDescriptor.open(files.get((int)ContentUris.parseId(uri)-1),ParcelFileDescriptor.MODE_READ_ONLY);
        }
        void setup()throws Exception{
            byte[] jpeg=Files.readAllBytes(new File("../res/drawable-nodpi/xt3_silver.jpg").toPath());
            for(int i=1;i<=2;i++){
                File file=new File(getContext().getCacheDir(),"sample"+i+".jpg");
                Files.write(file.toPath(),jpeg);
                ExifInterface ex=new ExifInterface(file);
                ex.setAttribute(ExifInterface.TAG_MAKE,"FUJIFILM");
                ex.setAttribute(ExifInterface.TAG_MODEL,"X-T3");
                ex.setAttribute(ExifInterface.TAG_FOCAL_LENGTH,"35/1");
                ex.setAttribute(ExifInterface.TAG_EXPOSURE_TIME,"0.004");
                ex.setAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS,"640");
                ex.setAttribute(ExifInterface.TAG_F_NUMBER,"2.8");
                ex.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL,"2026:12:21 09:03:11");
                ex.setAttribute(ExifInterface.TAG_ORIENTATION,i==1?"1":"6");
                ex.setAttribute(ExifInterface.TAG_GPS_LATITUDE,"1/1,2/1,3/1");
                ex.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF,"N");
                ex.saveAttributes();files.add(file);
            }
            File lut=new File(getContext().getCacheDir(),"invert.cube");
            Files.write(lut.toPath(),("TITLE \"Test 3D\"\nLUT_3D_SIZE 2\n1 1 1\n0 1 1\n1 0 1\n0 0 1\n"+
                    "1 1 0\n0 1 0\n1 0 0\n0 0 0\n").getBytes("UTF-8"));files.add(lut);
            File invalid=new File(getContext().getCacheDir(),"bad.jpg");
            Files.write(invalid.toPath(),new byte[]{1,2,3,4,5});files.add(invalid);
        }
    }
    Art art;TestScreen.Sink sink;
    ActivityController<StudioActivity> ctl;
    StudioActivity a;View root;
    ByteArrayOutputStream one=new ByteArrayOutputStream(),two=new ByteArrayOutputStream();
    void init()throws Exception{
        art=Robolectric.setupContentProvider(Art.class,"art");art.setup();
        sink=Robolectric.setupContentProvider(TestScreen.Sink.class,"media");
        ctl=Robolectric.buildActivity(StudioActivity.class).setup();a=ctl.get();
        root=a.getWindow().getDecorView();insets(a);
        ShadowContentResolver cr=Shadows.shadowOf(a.getContentResolver());
        cr.registerOutputStream(target(1),one);cr.registerOutputStream(target(2),two);
    }
    void pick(int... ids)throws Exception{
        ShadowActivity.IntentForResult open=Shadows.shadowOf(a).getNextStartedActivityForResult();
        assertEquals(Intent.ACTION_OPEN_DOCUMENT,open.intent.getAction());
        assertEquals("image/jpeg",open.intent.getType());assertTrue(open.intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE,false));
        ClipData data=new ClipData("sample",new String[]{"image/jpeg"},new ClipData.Item(image(ids[0])));
        for(int i=1;i<ids.length;i++)data.addItem(new ClipData.Item(image(ids[i])));
        Intent answer=new Intent();answer.setClipData(data);
        Shadows.shadowOf(a).receiveResult(open.intent,Activity.RESULT_OK,answer);
        waitFor(root,()->has(root,"35 mm") || has(root,"无法预览"));
        assertTrue(describe(root),has(root,"X-T3"));
    }
    @After public void after(){if(ctl!=null)ctl.close();}
    static Bitmap decode(ByteArrayOutputStream b){return BitmapFactory.decodeByteArray(b.toByteArray(),0,b.size());}
    @Test public void fullSensorJpeg()throws Exception{
        init();
        // Use a full-size generated color chart to exercise the real decoder and encoder.
        File input=new File(a.getCacheDir(),"chart.jpg");
        Bitmap source=Bitmap.createBitmap(6240,4160,Bitmap.Config.ARGB_8888);
        source.eraseColor(0xffbd4528);
        try(FileOutputStream stream=new FileOutputStream(input)){
            assertTrue(source.compress(Bitmap.CompressFormat.JPEG,97,stream));
        }finally{source.recycle();}
        art.files.add(input);
        byte[] before=Files.readAllBytes(input.toPath());
        StudioEngine.Recipe recipe=new StudioEngine.Recipe(3,CubeLut.preset(3),100,true,true,"XT",6240);
        StudioEngine.Copy copy=StudioEngine.export(a.getContentResolver(),image(5),recipe,1,"chart",()->false);
        BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;
        byte[] encoded=one.toByteArray();
        BitmapFactory.decodeByteArray(encoded,0,encoded.length,opts);
        assertEquals(copy.width,opts.outWidth);assertEquals(copy.height,opts.outHeight);
        assertEquals(Collections.singleton(1),sink.published);
        assertArrayEquals(before,Files.readAllBytes(input.toPath()));
        long heap=Runtime.getRuntime().maxMemory()>>20;
        if(heap>=512){
            assertFalse("Unexpected downsample at "+heap+" MiB: "+copy.width+"x"+copy.height,copy.reduced);
            assertEquals(6240+2*Math.round(6240*.07f),copy.width);
            assertTrue(copy.height>4160);
        }else{
            assertTrue(copy.width>0 && copy.height>0);
            if(heap<=256)assertTrue(copy.reduced);
        }
        opts.inJustDecodeBounds=false;opts.inSampleSize=8;
        Bitmap check=BitmapFactory.decodeByteArray(encoded,0,encoded.length,opts);
        int center=check.getPixel(check.getWidth()/2,check.getHeight()/2);check.recycle();
        assertEquals(Color.green(center),Color.red(center),4);
        assertEquals(Color.green(center),Color.blue(center),4);
        System.out.println("PASS 6240x4160, film + LUT, "+copy.width+"x"+copy.height+
                " output, reduced="+copy.reduced+", original exact, JVM "+heap+" MiB");
    }
    @Test public void studioBulk()throws Exception{
        init();byte[] original=Files.readAllBytes(art.files.get(0).toPath());
        pick(1,2,1);assertTrue(describe(root),has(root,"导出 2 张副本"));
        click(root,"暖阳");click(root,"胶片");settle(380);
        assertTrue(describe(root),has(root,"640"));capture(root,"oneplus13-studio");
        click(root,"下一张");waitFor(root,()->has(root,"X-T3"));
        click(root,"黑框");click(root,"银盐");first(root,SeekBar.class).setProgress(100);settle(350);
        capture(root,"oneplus13-portrait");
        click(root,"导出 2 张");waitFor(root,()->sink.published.size()==2);
        waitFor(root,()->ShadowDialog.getLatestDialog()!=null && ShadowDialog.getLatestDialog().isShowing());
        assertTrue(has(popup().getWindow().getDecorView(),"已导出 2 张"));yes();
        assertTrue(sink.deleted.isEmpty());
        Bitmap x=decode(one),y=decode(two);assertNotNull(x);assertNotNull(y);
        assertTrue(x.getWidth()>1280 && x.getHeight()>854 && x.getWidth()>x.getHeight());
        assertTrue(y.getWidth()>854 && y.getHeight()>1280 && y.getWidth()<y.getHeight());
        for(int i=0;i<2;i++){
            ContentValues v=sink.opened.get(i);
            assertEquals(StudioEngine.DESTINATION,v.getAsString("relative_path"));
            assertEquals("image/jpeg",v.getAsString("mime_type"));
            Bitmap b=i==0?x:y;int pixel=b.getPixel(b.getWidth()/2,b.getHeight()/2);
            assertTrue(Math.abs(Color.red(pixel)-Color.green(pixel))<4);
            assertTrue(Math.abs(Color.blue(pixel)-Color.green(pixel))<4);
            ExifInterface meta=new ExifInterface(new ByteArrayInputStream((i==0?one:two).toByteArray()));
            assertNull(meta.getAttribute(ExifInterface.TAG_GPS_LATITUDE));
            b.recycle();
        }
        assertArrayEquals(original,Files.readAllBytes(art.files.get(0).toPath()));
        System.out.println("PASS native JPEG batch, duplicate picker URI, orientation, border, silver monochrome, GPS stripped, original exact");
    }
    @Test @Config(qualifiers="zh-rCN-w320dp-h640dp-xhdpi",fontScale=1.3f)
    public void customAndFailure()throws Exception{
        init();pick(1,4);click(root,"导入 LUT");yes();
        ShadowActivity.IntentForResult launched=Shadows.shadowOf(a).getNextStartedActivityForResult();
        assertEquals("*/*",launched.intent.getType());
        Shadows.shadowOf(a).receiveResult(launched.intent,Activity.RESULT_OK,new Intent().setData(image(3)));
        waitFor(root,()->has(root,"Test 3D"));
        click(root,"无框");click(root,"EXIF 水印");
        first(root,SeekBar.class).setProgress(100);settle(360);capture(root,"small-studio");
        click(root,"导出 2 张");
        waitFor(root,()->sink.published.size()==1 && ShadowDialog.getLatestDialog().isShowing());
        assertTrue(has(popup().getWindow().getDecorView(),"失败的序号 [2]"));
        Bitmap out=decode(one),in=BitmapFactory.decodeFile(art.files.get(0).getPath());
        assertEquals(in.getWidth(),out.getWidth());assertEquals(in.getHeight(),out.getHeight());
        int old=in.getPixel(200,200),now=out.getPixel(200,200);
        assertEquals(255-Color.green(old),Color.green(now),8);
        assertEquals(1,sink.opened.size());yes();
        System.out.println("PASS selected 3D LUT applied to output, skipped malformed JPEG, small font-scaled layout");
    }
    @Test @Config(qualifiers="zh-rCN-w880dp-h400dp-land-xhdpi")
    public void horizontalAndCancellation()throws Exception{
        init();pick(1);click(root,"白框");click(root,"青岚");settle(320);
        capture(root,"landscape-studio");
        StudioEngine.Recipe settings=new StudioEngine.Recipe(1,null,0,true,true,"",2048);
        try{StudioEngine.export(a.getContentResolver(),image(1),settings,1,"sample",()->one.size()>0);fail();}
        catch(InterruptedIOException expected){}
        assertEquals(Collections.singleton(1),sink.deleted);
        assertTrue(sink.published.isEmpty());
        System.out.println("PASS interrupted studio write: only unfinished pending copy deleted");
    }
}

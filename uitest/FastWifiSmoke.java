import android.app.*;
import android.content.*;
import android.net.*;
import android.view.*;
import android.widget.*;
import cn.xtlink.camera.MainActivity;
import java.io.*;
import java.net.Socket;
import java.util.*;
import java.util.concurrent.*;
import org.junit.*;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.*;

/** Real JPEG decoding + Android UI + a local camera peer that counts PTP requests. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,qualifiers="zh-rCN-w400dp-h880dp-576dpi",shadows={WifiSmoke.CameraRoute.class,WifiSmoke.Routes.class})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class FastWifiSmoke {
    private ActivityController<MainActivity> ctl;
    private MainActivity app;
    private View root;
    private final ExecutorService server=Executors.newSingleThreadExecutor();
    private WifiSmoke.Channels channels;
    private Future<Void> peer;
    private WifiSmoke.Destination media;
    private final ByteArrayOutputStream target=new ByteArrayOutputStream();
    @Before public void start()throws Exception{
        WifiSmoke.wifi=new Network(814);WifiSmoke.mobile=new Network(815);WifiSmoke.joined=true;
        WifiSmoke.FILE=WifiSmoke.jpeg(2048,1200);WifiSmoke.PREVIEW=WifiSmoke.jpeg(160,96);
        ctl=Robolectric.buildActivity(MainActivity.class).setup();
        app=ctl.get();root=app.getWindow().getDecorView();
        media=Robolectric.setupContentProvider(WifiSmoke.Destination.class,"media");
        Shadows.shadowOf(app.getContentResolver()).registerOutputStream(Uri.parse("content://media/external_primary/images/media/1"),target);
    }
    private void connect(WifiSmoke.Scenario scenario)throws Exception{connect(scenario,null);}
    private void connect(WifiSmoke.Scenario scenario,CountDownLatch gate)throws Exception{
        channels=WifiSmoke.route=new WifiSmoke.Channels();
        channels.metadataGate=gate;
        peer=server.submit(()->{
            try(Socket s=channels.listen.accept()){
                WifiSmoke.serve(s,channels,scenario,new CountDownLatch(1));
            }
            return null;
        });
        XtSmoke.press(root,"连接 X-T3");
        WifiSmoke.await(root,scenario==WifiSmoke.Scenario.MANY?"DSCF0001.JPG":"DSCF2739.JPG",peer);
        XtSmoke.settle(130);
    }
    private void disconnect()throws Exception{
        XtSmoke.press(root,"断开");peer.get(3,TimeUnit.SECONDS);
        XtSmoke.settle(60);channels.close();
    }
    private GridView grid(){return XtSmoke.grid(root);}
    private void select()throws Exception{
        GridView grid=grid();
        grid.performItemClick(grid.getChildAt(0),0,grid.getItemIdAtPosition(0));XtSmoke.settle(60);
    }
    private static AlertDialog dialog(){
        AlertDialog alert=(AlertDialog)ShadowDialog.getLatestDialog();assertTrue(alert.isShowing());return alert;
    }
    private String rows(){return app.getSharedPreferences("diagnostics_v1",Context.MODE_PRIVATE).getString("rows","");}
    @After public void end()throws Exception{
        if(ctl!=null)ctl.close();if(channels!=null)channels.close();
        WifiSmoke.route=null;server.shutdownNow();server.awaitTermination(3,TimeUnit.SECONDS);
    }
    private static ImageView tilePhoto(GridView grid){
        return (ImageView)((ViewGroup)grid.getChildAt(0)).getChildAt(1);
    }
    @Test public void reconnectUsesCachedBitmapAndRecoversCorruptEntry()throws Exception{
        connect(WifiSmoke.Scenario.VIEW_ONLY);
        assertNotNull(tilePhoto(grid()).getDrawable());
        assertEquals(1,channels.thumbs);assertEquals(1,channels.infos);
        disconnect();
        File dir=new File(app.getCacheDir(),"thumbs-v1");
        File[] cached=dir.listFiles();assertNotNull(cached);assertEquals(1,cached.length);
        assertTrue(cached[0].getName().matches("[0-9a-f]{64}"));
        connect(WifiSmoke.Scenario.VIEW_ONLY);
        assertNotNull(tilePhoto(grid()).getDrawable());
        assertEquals("must revalidate the metadata",1,channels.infos);
        assertEquals("warm reconnect should not ask the camera for this thumbnail",0,channels.thumbs);
        assertTrue(rows(),rows().contains("CACHE_HIT"));disconnect();
        try(FileOutputStream bad=new FileOutputStream(cached[0])){bad.write(new byte[]{1,2,3});}
        connect(WifiSmoke.Scenario.VIEW_ONLY);
        assertEquals(1,channels.thumbs);assertNotNull(tilePhoto(grid()).getDrawable());disconnect();
        assertTrue(cached[0].length()>3);
        XtSmoke.press(root,"传图管理");XtSmoke.settle(250);
        ListView items=dialog().getListView();
        items.performItemClick(items.getChildAt(0),0,items.getItemIdAtPosition(0));XtSmoke.settle(90);
        dialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();XtSmoke.settle(150);
        assertEquals(0,dir.listFiles().length);
        System.out.println("PASS cold/warm/corrupt thumbnail requests 1/0/1, metadata rechecked and cleanup verified");
    }
    private static void touch(ImageView image,int action,long down){
        MotionEvent e=MotionEvent.obtain(down,android.os.SystemClock.uptimeMillis(),action,image.getWidth()/2f,image.getHeight()/2f,0);
        image.dispatchTouchEvent(e);e.recycle();
    }
    private static float scale(ImageView image){
        float[] values=new float[9];image.getImageMatrix().getValues(values);return values[0];
    }
    private static void doubleTap(ImageView image){
        for(int tap=0;tap<2;tap++){
            long start=android.os.SystemClock.uptimeMillis();
            touch(image,MotionEvent.ACTION_DOWN,start);
            ShadowLooper.idleMainLooper(25,TimeUnit.MILLISECONDS);
            touch(image,MotionEvent.ACTION_UP,start);
            ShadowLooper.idleMainLooper(80,TimeUnit.MILLISECONDS);
        }
    }
    // Standard little-endian TIFF sample, portrait orientation, f/2.8, 1/250 s, ISO 640, 35 mm.
    private static byte[] portraitFixture(byte[] jpeg){
        java.nio.ByteBuffer t=java.nio.ByteBuffer.allocate(116).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        t.putShort((short)0x4949).putShort((short)42).putInt(8);
        t.putShort((short)2);
        t.putShort((short)0x0112).putShort((short)3).putInt(1).putInt(6);
        t.putShort((short)0x8769).putShort((short)4).putInt(1).putInt(38);
        t.putInt(0);
        t.putShort((short)4);
        t.putShort((short)0x829a).putShort((short)5).putInt(1).putInt(92);
        t.putShort((short)0x829d).putShort((short)5).putInt(1).putInt(100);
        t.putShort((short)0x8827).putShort((short)3).putInt(1).putInt(640);
        t.putShort((short)0x920a).putShort((short)5).putInt(1).putInt(108);
        t.putInt(0);
        t.putInt(1).putInt(250).putInt(28).putInt(10).putInt(35).putInt(1);
        java.nio.ByteBuffer bytes=java.nio.ByteBuffer.allocate(jpeg.length+126);
        bytes.put(jpeg,0,2).putShort((short)0xffe1).putShort((short)124);
        bytes.put(new byte[]{'E','x','i','f',0,0}).put(t.array()).put(jpeg,2,jpeg.length-2);
        return bytes.array();
    }
    @Test public void previewThenSaveDownloadsOnlyOnce()throws Exception{
        WifiSmoke.FILE=portraitFixture(WifiSmoke.FILE);
        connect(WifiSmoke.Scenario.LARGE);
        GridView grid=grid();
        grid.getOnItemLongClickListener().onItemLongClick(grid,grid.getChildAt(0),0,grid.getItemIdAtPosition(0));
        XtSmoke.settle(70);
        AlertDialog detail=dialog();
        Button button=detail.getButton(DialogInterface.BUTTON_NEUTRAL);
        assertEquals("看大图",button.getText().toString());button.performClick();
        View box=detail.getWindow().getDecorView();
        long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(!"保存这张".contentEquals(button.getText()) && !WifiSmoke.has(box,"读取失败") && System.nanoTime()<limit){
            if(peer.isDone())peer.get();XtSmoke.settle(30);
        }
        assertTrue(XtSmoke.dump(box)+"\n"+rows(),WifiSmoke.has(box,"2048 × 1200"));
        ArrayList<View> views=new ArrayList<>();
        box.findViewsWithText(views,"双击或双指缩放",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        assertEquals(1,views.size());ImageView zoom=(ImageView)views.get(0);
        for(String field:new String[]{"35 mm","f/2.8","1/250 s","ISO 640"})assertTrue("missing EXIF "+field,WifiSmoke.has(box,field));
        android.graphics.Bitmap oriented=((android.graphics.drawable.BitmapDrawable)zoom.getDrawable()).getBitmap();
        assertEquals(1200,oriented.getWidth());assertEquals(2048,oriented.getHeight());
        float fit=scale(zoom);assertTrue(fit>0);
        doubleTap(zoom);assertTrue("double tap did not zoom",scale(zoom)>2*fit);
        ShadowLooper.idleMainLooper(450,TimeUnit.MILLISECONDS);doubleTap(zoom);
        assertEquals(fit,scale(zoom),.01f);
        assertEquals(1,channels.downloads);
        File dir=new File(app.getCacheDir(),"detail");
        File[] files=dir.listFiles();assertEquals(1,files.length);
        assertArrayEquals(WifiSmoke.FILE,java.nio.file.Files.readAllBytes(files[0].toPath()));
        detail.getButton(DialogInterface.BUTTON_POSITIVE).performClick();XtSmoke.settle(90);
        XtSmoke.press(root,"保存 1 张");WifiSmoke.await(root,"本次已存 1 张",peer);
        assertTrue(WifiSmoke.has(root,"2048 × 1200"));
        assertEquals(1,channels.downloads);assertEquals(2,channels.blocks);
        assertArrayEquals(WifiSmoke.FILE,target.toByteArray());assertEquals(0,dir.listFiles().length);
        assertEquals(Collections.singletonList("DSCF2739.JPG"),media.published);
        disconnect();
        System.out.println("PASS 2048x1200 JPEG, portrait EXIF, shooting settings, double-tap zoom, 1 download in 2 blocks, exact bytes and no residue");
    }

    @Test public void reportsActualSize()throws Exception{
        connect(WifiSmoke.Scenario.RESIZED);select();
        XtSmoke.press(root,"保存 1 张");WifiSmoke.await(root,"本次已存 1 张",peer);XtSmoke.settle(100);
        AlertDialog warning=dialog();
        assertTrue(WifiSmoke.has(warning.getWindow().getDecorView(),"调手机图尺寸"));
        assertTrue(rows().contains("SMALL_IMAGE"));assertArrayEquals(WifiSmoke.FILE,target.toByteArray());
        warning.getButton(DialogInterface.BUTTON_POSITIVE).performClick();XtSmoke.settle(70);
        disconnect();
        System.out.println("PASS 6240x4160 metadata vs 2048x1200 JPEG produces a resize notice");
    }
    @Test public void noDownloadAfterReplacement()throws Exception{
        connect(WifiSmoke.Scenario.CHANGED);select();
        XtSmoke.press(root,"保存 1 张");WifiSmoke.await(root,"本次已存 0 张",peer);XtSmoke.settle(90);
        AlertDialog warning=dialog();
        assertTrue(WifiSmoke.has(warning.getWindow().getDecorView(),"已经变化"));
        assertEquals(0,channels.downloads);assertEquals(1,media.deleted);
        assertTrue(media.published.isEmpty());assertEquals(0,target.size());
        warning.getButton(DialogInterface.BUTTON_POSITIVE).performClick();XtSmoke.settle(60);
        XtSmoke.press(root,"清空");disconnect();
        System.out.println("PASS same handle and filename with a changed camera date: no download and no published row");
    }
    @Test public void resumeWhenNextThumbnailStalls()throws Exception{
        connect(WifiSmoke.Scenario.WAIT_INFO);
        assertEquals(2,channels.infos);assertEquals(1,channels.thumbs);
        select();XtSmoke.press(root,"保存 1 张");XtSmoke.settle(80);
        XtSmoke.press(root,"断开");XtSmoke.settle(60);
        dialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        // Pump the UI until the disconnect dialog has actually been handled.
        // Import receipts are committed on a separate worker and must survive disconnect.
        assertFalse("Check SQLite temp path. "+rows(),rows().contains("HISTORY_FAIL"));
        WifiSmoke.await(root,"待续传 1 张",peer);
        peer.get(3,TimeUnit.SECONDS);
        assertFalse(rows(),rows().contains("HISTORY_FAIL"));
        assertEquals(0,channels.downloads);assertTrue(media.published.isEmpty());channels.close();
        ctl.close();
        ctl=Robolectric.buildActivity(MainActivity.class).setup();
        app=ctl.get();root=app.getWindow().getDecorView();
        Shadows.shadowOf(app.getContentResolver()).registerOutputStream(Uri.parse("content://media/external_primary/images/media/1"),target);
        connect(WifiSmoke.Scenario.GALLERY);
        XtSmoke.press(root,"核对并续传");XtSmoke.settle(90);
        dialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        WifiSmoke.await(root,"本次已存 1 张",peer);XtSmoke.settle(60);
        assertEquals(1,channels.downloads);assertArrayEquals(WifiSmoke.FILE,target.toByteArray());
        assertFalse(WifiSmoke.has(root,"待续传"));disconnect();
        System.out.println("PASS abrupt close during a stalled metadata read, recreate activity and resume the selected file exactly once");
    }

    @Test public void selectScreenDuringSlowMetadataRead()throws Exception{
        CountDownLatch gate=new CountDownLatch(1);
        connect(WifiSmoke.Scenario.MANY,gate);
        int shown=grid().getLastVisiblePosition()+1;
        assertTrue(shown>3);assertEquals(1,channels.thumbs);
        XtSmoke.press(root,"选本屏");
        grid().setSelection(120);XtSmoke.settle(50);
        gate.countDown();
        WifiSmoke.await(root,"保存 "+shown+" 张",peer);
        XtSmoke.press(root,"已选");XtSmoke.settle(160);
        assertEquals(shown,grid().getCount());
        assertTrue(WifiSmoke.has(root,"DSCF0001.JPG"));
        assertFalse(WifiSmoke.has(root,"DSCF0121.JPG"));
        assertTrue(channels.infos<60);assertEquals(0,channels.downloads);
        XtSmoke.press(root,"清空");XtSmoke.settle(60);
        // A normal CloseSession is only possible once the view has finished the in-flight tile read.
        long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(6);
        for(;;){
            boolean loaded=grid().getChildCount()>0;
            for(int i=0;i<grid().getChildCount();i++)
                loaded&=((ImageView)((ViewGroup)grid().getChildAt(i)).getChildAt(1)).getDrawable()!=null;
            if(loaded)break;
            assertTrue("screen tiles never became ready",System.nanoTime()<limit);XtSmoke.settle(30);
        }
        disconnect();
        System.out.println("PASS selected all "+shown+" original on-screen entries during an interrupted metadata read and scroll");
    }

    @Test public void reconnectHintsCannotBeSelectedEarly()throws Exception{
        connect(WifiSmoke.Scenario.MANY);
        int children=grid().getChildCount();
        String last=String.format(java.util.Locale.US,"DSCF%04d.JPG",children);
        WifiSmoke.await(root,last,peer);XtSmoke.settle(150);
        assertEquals(children,channels.thumbs);disconnect();
        CountDownLatch gate=new CountDownLatch(1);
        connect(WifiSmoke.Scenario.MANY,gate);
        try{
            WifiSmoke.await(root,"缓存",peer);
            assertTrue(rows(),rows().contains("INDEX_HIT"));
            assertEquals(0,channels.thumbs);
            GridView list=grid();
            list.performItemClick(list.getChildAt(1),1,list.getItemIdAtPosition(1));XtSmoke.settle(45);
            assertFalse("cannot select an unverified hint",WifiSmoke.has(root,"保存 1 张"));
        }finally{gate.countDown();}
        WifiSmoke.await(root,last,peer);XtSmoke.settle(150);
        assertEquals(0,channels.thumbs);assertEquals(0,channels.downloads);
        assertEquals(children,channels.infos);assertFalse(WifiSmoke.has(root,"缓存"));
        disconnect();
        System.out.println("PASS warm directory: "+children+" cached thumbnails, zero re-downloads, disabled until verified");
    }
    @Test public void largeCatalogStaysLazyAndCancellable()throws Exception{
        connect(WifiSmoke.Scenario.MANY);
        assertEquals(240,grid().getCount());
        XtSmoke.settle(350);int first=channels.thumbs;
        assertTrue(first>0 && first<=grid().getChildCount());
        assertTrue(channels.infos<36);
        XtSmoke.press(root,"选未存");XtSmoke.settle(180);
        XtSmoke.press(root,"取消读取");WifiSmoke.await(root,"已停止读取",peer);
        assertTrue(channels.infos<240);assertTrue(rows().contains("CATALOG_STOP"));
        XtSmoke.press(root,"选未存");WifiSmoke.await(root,"保存 240 张",peer);
        assertTrue(channels.thumbs<36);assertEquals(0,channels.downloads);
        assertTrue(channels.infos<=241);
        System.out.println("PASS 240 photos, first grid "+first+" thumbnail calls, scan cancelled/resumed, total thumbs="+channels.thumbs+" info="+channels.infos+" original=0");
        XtSmoke.press(root,"清空");disconnect();
    }
}

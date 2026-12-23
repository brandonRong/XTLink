package cn.xtlink.camera;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.Socket;
import java.util.*;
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
public class FieldSmoke {
    ActivityController<MainActivity> ctl;
    MainActivity a;
    View root;
    RemoteTest.Peer peer;
    TestScreen.Sink sink;
    ByteArrayOutputStream out;
    void start(boolean ble,int count)throws Exception{start(ble,count,6);}
    void start(boolean ble,int count,int mode)throws Exception{
        ctl=Robolectric.buildActivity(MainActivity.class).setup();
        a=ctl.get();root=a.getWindow().getDecorView();insets(a);
        sink=Robolectric.setupContentProvider(TestScreen.Sink.class,"media");
        out=new ByteArrayOutputStream();
        Shadows.shadowOf(a.getContentResolver()).registerOutputStream(
            Uri.parse("content://media/external_primary/images/media/1"),out);
        peer=new RemoteTest.Peer(ble,mode);peer.count=count;
        peer.jpg=Files.readAllBytes(new File("../res/drawable-nodpi/xt3_silver.jpg").toPath());
        sink.bytes=peer.jpg.length;
        FujiWifi cam=new FujiWifi(new Socket(RemoteTest.LOCAL,peer.command.getLocalPort()),peer,ble);
        java.lang.reflect.Method method=MainActivity.class.getDeclaredMethod("begin",String.class,Camera.class,android.net.Network.class);
        method.setAccessible(true);method.invoke(a,"Wi-Fi",cam,null);
        waitFor(root,()->first(root,GridView.class)!=null && peer.thumb>=count);
    }
    @After public void finish()throws Exception{
        try{
            if(a!=null){a.end("关闭",false);settle(100);}
            if(peer!=null)peer.close();
        }finally{if(ctl!=null)ctl.close();}
    }
    void launch(String title)throws Exception{
        click(root,"工具");item(title);yes();
    }
    void drive(String title)throws Exception{
        launch("无线监视器");
        waitFor(root,()->has(root,"正在取景"));
        assertEquals(0,peer.calls);
        Finder finder=first(root,Finder.class);
        assertNotNull(finder);assertTrue(finder.getHeight()>=a.dp(120));
        long now=SystemClock.uptimeMillis();
        for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
            MotionEvent e=MotionEvent.obtain(now,now,action,finder.getWidth()/2f,finder.getHeight()/2f,0);
            finder.dispatchTouchEvent(e);e.recycle();
        }
        waitFor(root,()->peer.focus==0x03020704 && button(root,"拍照").isEnabled());
        click(root,"+");waitFor(root,()->peer.steps==1 && button(root,"拍照").isEnabled());
        ShadowLooper.idleMainLooper(1300,java.util.concurrent.TimeUnit.MILLISECONDS);
        waitFor(root,()->has(root,"F2.8") && has(root,"ISO 640"));
        capture(root,title);
        click(root,"ISO");item("1250");waitFor(root,()->peer.appliedIso==1250 && button(root,"拍照").isEnabled());
    }
    @Test public void liveToLocalAlbum()throws Exception{
        start(true,1);drive("oneplus13-monitor");
        click(root,"拍后导入");
        TextView shutter=button(root,"拍照");
        shutter.performClick();shutter.performClick();
        waitFor(root,()->has(root,"相机胶卷"));
        assertEquals(1,peer.calls);assertEquals(1,peer.downloads);
        assertArrayEquals(peer.jpg,out.toByteArray());
        assertEquals("DSCF0002.JPG",sink.opened.get(0).getAsString("_display_name"));
        assertEquals(Collections.singleton(1),sink.published);
        assertEquals(2,first(root,GridView.class).getCount());
        yes();assertTrue(a.diag.rows().contains("LIVE_FRAME"));
        System.out.println("PASS native live view -> tap AF, step, no double shutter, JPEG on phone exactly once");
    }
    @Test @Config(qualifiers="zh-rCN-w880dp-h400dp-land-xhdpi")
    public void landscapeAndPause()throws Exception{
        start(false,2);drive("landscape-monitor");
        TextView shutter=button(root,"拍照");
        ctl.pause();shutter.performClick();settle(850);ctl.resume();
        waitFor(root,()->has(root,"相机胶卷"));assertEquals(0,peer.calls);
        assertEquals(peer.opened,peer.closed);
        System.out.println("PASS landscape live view: pausing disarms stale shutter and ends live mode");
    }
    @Test public void freshBaselineAtViewfinderEntry()throws Exception{
        start(true,1);
        // An image appeared after entering the album but before opening the monitor.
        peer.count=2;
        launch("无线监视器");waitFor(root,()->has(root,"正在取景"));
        click(root,"拍后导入");click(root,"拍照");
        waitFor(root,()->has(root,"相机胶卷"));
        assertEquals(1,peer.calls);assertEquals(1,peer.downloads);
        assertEquals(1,sink.opened.size());
        assertEquals("DSCF0003.JPG",sink.opened.get(0).getAsString("_display_name"));
        assertArrayEquals(peer.jpg,out.toByteArray());
        yes();
        System.out.println("PASS photo inserted before entering monitor is not imported after remote shot");
    }
    @Test public void repeatedCameraQueue()throws Exception{
        start(false,1,1);
        assertEquals(0,peer.downloads);
        assertTrue(has(popup().getWindow().getDecorView(),"接收机身队列"));
        yes();waitFor(root,()->has(root,"等待机身下一张"));
        assertEquals(1,peer.downloads);
        for(int n=1;n<=3;n++){
            click(root,"立即检查");
            final int completed=n;
            waitFor(root,()->has(root,"已检查 "+completed+" 次") || has(root,"接收已暂停"));
        }
        assertTrue(describe(root),has(root,"接收已暂停") && has(root,"重复"));
        assertEquals(1,peer.downloads);assertEquals(1,sink.published.size());
        assertArrayEquals(peer.jpg,out.toByteArray());assertEquals(0,peer.calls);
        click(root,"停止并返回");waitFor(root,()->has(root,"相机胶卷"));
        System.out.println("PASS explicit queue consent, identical repeated item pauses without duplicate or camera write");
    }
    @Test public void watchOnlyNew()throws Exception{
        start(true,3);launch("拍完自动传");
        waitFor(root,()->has(root,"可以拍摄"));
        assertEquals(0,peer.downloads);
        peer.count=4;
        click(root,"立即检查");waitFor(root,()->has(root,"刚刚已保存"));
        capture(root,"oneplus13-watch");
        click(root,"立即检查");waitFor(root,()->has(root,"本次没有新文件"));
        assertEquals("DSCF0004.JPG",sink.opened.get(0).getAsString("_display_name"));
        assertEquals(1,peer.downloads);assertArrayEquals(peer.jpg,out.toByteArray());
        peer.count=2;
        click(root,"立即检查");waitFor(root,()->has(root,"接收已暂停"));
        assertEquals(1,peer.downloads);
        click(root,"停止并返回");waitFor(root,()->has(root,"相机胶卷"));
        System.out.println("PASS foreground watch skips old photos, receives one new JPEG, detects broken overlap");
    }
    @Test public void shutterResultLost()throws Exception{
        start(true,1);peer.dropShutter=true;
        launch("无线监视器");waitFor(root,()->has(root,"正在取景"));
        click(root,"拍照");waitFor(root,()->has(root,"快门结果未知"));
        assertEquals(1,peer.calls);assertEquals(0,peer.downloads);assertTrue(sink.opened.isEmpty());
        String log=a.diag.rows();
        assertTrue(log,log.contains("REMOTE_FAIL PTP100E/EOF"));
        assertFalse(log.contains("DSCF"));assertFalse(log.contains("192.168."));
        System.out.println("PASS disconnected after shutter, no automatic retry, specific command in feedback");
    }
    @Test public void slotDenied()throws Exception{
        start(true,2);peer.rejectSlot=true;
        click(root,"工具");item("切到卡 2");yes();
        waitFor(root,()->has(root,"201D"));
        assertEquals(1,peer.slot);assertEquals(0,peer.calls);
        String log=a.diag.rows();
        assertTrue(log,log.contains("SLOT_FAIL PTP1016.D244/201D"));
        assertFalse(log.contains("DSCF"));assertFalse(log.contains("192.168."));
        System.out.println("PASS refused wireless slot switch, includes property and response only");
    }
    @Test public void bodyFiltersSlotTimings()throws Exception{
        start(true,2);peer.prefix=MediaTest.rated(5,java.nio.ByteOrder.BIG_ENDIAN);
        click(root,"工具");item("机身精选");item("★★★★★");yes();
        waitFor(root,()->has(root,"5★及以上"));
        assertEquals(2,peer.downloads);
        click(root,"工具");item("切到卡 2");yes();
        waitFor(root,()->has(root,"卡 2") && peer.thumb==4);
        click(root,"工具");item("连接耗时");
        assertTrue(describe(popup().getWindow().getDecorView()),has(popup().getWindow().getDecorView(),"首张缩略图"));
        yes();assertEquals(0,peer.calls);
        System.out.println("PASS 5-star filter, confirmed slot switch, stage timing, no shutter command");
    }
}

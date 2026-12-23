import android.app.*;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import cn.xtlink.camera.MainActivity;
import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.*;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,qualifiers="zh-rCN-w400dp-h880dp-576dpi")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class GallerySmoke {
    private ActivityController<MainActivity> controller;
    private MainActivity a;
    private View root;
    private Card card;
    private Album album;
    private byte[] data;
    private final List<ByteArrayOutputStream> writes=new ArrayList<>();
    private static final long DAY=86400000L;
    private static final long DATE=1700552090000L;
    private static final Uri DCIM=DocumentsContract.buildTreeDocumentUri("gallerycard","DCIM");
    private static Uri media(int i){return Uri.parse("content://media/external_primary/images/media/"+i);}
    private static Uri file(int i){return DocumentsContract.buildDocumentUriUsingTree(DCIM,"p"+i);}

    public static class Card extends XtSmoke.Card {
        int shift,rows=6;
        boolean extra,unknown,changed;
        @Override public Cursor query(Uri uri,String[] cols,String sel,String[] args,String order){
            MatrixCursor c=new MatrixCursor(cols);
            if(uri.getPath().endsWith("/children")){
                if(shift>0)c.addRow(new Object[]{"new","DSCF9999.JPG","image/jpeg",f.length(),DATE+DAY});
                for(int i=1;i<=rows;i++){
                    String name=String.format(Locale.US,"DSCF%04d.JPG",i);
                    long date=DATE+i*1000L-(i<4?DAY:0);
                    if(changed && i==5)date+=1000;
                    if(unknown && i==1)date=0;
                    c.addRow(new Object[]{"p"+i,name,"image/jpeg",f.length(),date});
                }
                if(extra)c.addRow(new Object[]{"raw","DSCF0006.RAF","image/x-fuji-raf",321L,DATE+6000L});
            }
            ++reads;return c;
        }
    }
    public static class Album extends XtSmoke.AlbumSink {
        Set<Long> visible=new HashSet<>();
        List<Long> deleted=new ArrayList<>();
        @Override public int update(Uri uri,ContentValues values,String sel,String[] args){
            int n=super.update(uri,values,sel,args);
            visible.add(ContentUris.parseId(uri));return n;
        }
        @Override public int delete(Uri uri,String sel,String[] args){
            long id=ContentUris.parseId(uri);visible.remove(id);deleted.add(id);return 1;
        }
        @Override public Cursor query(Uri uri,String[] cols,String sel,String[] args,String sort){
            MatrixCursor c=new MatrixCursor(cols);
            if(visible.contains(ContentUris.parseId(uri))){
                MatrixCursor.RowBuilder row=c.newRow();
                for(String col:cols)row.add(col.equals("_size")?f.length():0);
            }
            return c;
        }
    }

    @Before public void setUp()throws Exception{
        controller=Robolectric.buildActivity(MainActivity.class).setup();
        a=controller.get();root=a.getWindow().getDecorView();
        card=Robolectric.setupContentProvider(Card.class,"gallerycard");
        album=Robolectric.setupContentProvider(Album.class,"media");
        data=java.nio.file.Files.readAllBytes(card.f.toPath());
        for(int i=1;i<=16;i++){
            ByteArrayOutputStream out=new ByteArrayOutputStream();writes.add(out);
            Shadows.shadowOf(a.getContentResolver()).registerOutputStream(media(i),out);
        }
    }
    @After public void done(){if(controller!=null)controller.close();}
    private static boolean has(View tree,String value){
        for(TextView t:XtSmoke.texts(tree))if(t.getText().toString().contains(value))return true;
        return false;
    }
    private void press(String s){XtSmoke.press(root,s);}
    private GridView grid(){return XtSmoke.grid(root);}
    private static void waitFor(java.util.function.BooleanSupplier ok)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(6);
        while(!ok.getAsBoolean() && System.nanoTime()<end)XtSmoke.settle(30);
        assertTrue("condition timed out",ok.getAsBoolean());
    }
    private void waitText(String s)throws Exception{
        try{waitFor(()->has(root,s));}catch(AssertionError e){XtSmoke.dump(root);throw e;}
    }
    private void connect()throws Exception{
        press("读卡器导入");
        ShadowActivity.IntentForResult launch=Shadows.shadowOf(a).getNextStartedActivityForResult();
        for(int i=1;i<=card.rows;i++)input(i,new ByteArrayInputStream(data));
        Shadows.shadowOf(a).receiveResult(launch.intent,Activity.RESULT_OK,new Intent().setData(DCIM));
        waitFor(()->grid()!=null && grid().getChildCount()>0);XtSmoke.settle(320);
    }
    private void input(int i,InputStream stream){Shadows.shadowOf(a.getContentResolver()).registerInputStream(file(i),stream);}
    private static AlertDialog popup(){
        AlertDialog d=(AlertDialog)ShadowDialog.getLatestDialog();assertNotNull(d);assertTrue(d.isShowing());return d;
    }
    private static void button(int which)throws Exception{
        assertTrue(popup().getButton(which).performClick());XtSmoke.settle(60);
    }
    private void tap(int pos)throws Exception{
        GridView grid=grid();
        grid.performItemClick(grid.getChildAt(pos),pos,grid.getItemIdAtPosition(pos));XtSmoke.settle(30);
    }
    private static void choose(int index)throws Exception{
        ListView list=popup().getListView();
        assertTrue(list.performItemClick(list.getChildAt(index),index,list.getItemIdAtPosition(index)));XtSmoke.settle(80);
    }
    private static void motion(GridView grid,long down,int action,float x,float y){
        MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
        grid.dispatchTouchEvent(e);e.recycle();
    }

    @Test public void studioOpensPublishedJpegs()throws Exception{
        connect();tap(0);tap(1);press("工具");XtSmoke.settle(90);
        ListView tools=popup().getListView();
        int pos=-1;
        for(int i=0;i<tools.getCount();i++)if(tools.getItemAtPosition(i).toString().contains("照片工坊"))pos=i;
        assertTrue(pos>=0);choose(pos);button(DialogInterface.BUTTON_POSITIVE);
        waitFor(()->album.published.size()==2 && has(root,"本次已存 2 张"));
        ShadowActivity.IntentForResult launch=Shadows.shadowOf(a).getNextStartedActivityForResult();
        assertNotNull(launch);assertEquals("cn.xtlink.camera.StudioActivity",launch.intent.getComponent().getClassName());
        assertEquals(Arrays.asList(media(1),media(2)),launch.intent.getParcelableArrayListExtra("studio-files"));
        System.out.println("PASS save selected JPEGs -> studio receives the two published MediaStore items");
    }
    @Test public void quickReturnGridAndDrag()throws Exception{
        connect();assertEquals(3,grid().getNumColumns());
        View left=grid().getChildAt(0),right=grid().getChildAt(2);
        long down=SystemClock.uptimeMillis();float cy=left.getHeight()/2f;
        motion(grid(),down,MotionEvent.ACTION_DOWN,left.getLeft()+30,cy);
        motion(grid(),down,MotionEvent.ACTION_MOVE,right.getLeft()+30,cy);
        motion(grid(),down,MotionEvent.ACTION_UP,right.getLeft()+30,cy);
        XtSmoke.settle(60);assertTrue(XtSmoke.dump(root),has(root,"保存 3 张"));
        press("3 列");XtSmoke.settle(80);assertEquals(5,grid().getNumColumns());
        press("5 列");XtSmoke.settle(80);assertEquals(7,grid().getNumColumns());
        press("已选");XtSmoke.settle(60);assertEquals(3,grid().getCount());
        a.onBackPressed();XtSmoke.settle(50);
        assertNull(grid());assertTrue(has(root,"返回胶卷"));
        ShadowLooper.idleMainLooper(45,TimeUnit.SECONDS);
        press("返回胶卷");XtSmoke.settle(80);
        assertEquals(3,grid().getCount());assertTrue(has(root,"保存 3 张"));
        assertEquals(1,card.reads);
        press("首页");ShadowLooper.idleMainLooper(61,TimeUnit.SECONDS);
        assertTrue(XtSmoke.dump(root),has(root,"停留已满一分钟"));
        assertFalse(has(root,"返回胶卷"));
        connect();assertEquals(7,grid().getNumColumns());
        assertFalse(has(root,"保存 3 张"));
        System.out.println("PASS horizontal range, 3/5/7, one catalog read, resume at 45s and close at 60s");
    }

    @Test public void datesFormatAndSelections()throws Exception{
        card.extra=true;connect();
        tap(0);
        press("筛选");XtSmoke.settle(110);
        AlertDialog panel=popup();
        View pick=panel.getWindow().getDecorView();
        XtSmoke.press(pick,"JPEG");XtSmoke.press(pick,"全部日期");XtSmoke.settle(80);
        assertEquals(3,popup().getListView().getCount());
        choose(2);
        assertTrue(panel.isShowing());
        assertTrue(panel.getButton(DialogInterface.BUTTON_POSITIVE).performClick());
        XtSmoke.settle(80);
        assertEquals(3,grid().getCount());
        assertTrue(has(root,"DSCF0001.JPG"));assertFalse(has(root,"DSCF0006.RAF"));
        assertTrue(has(root,"保存 1 张"));
        press("选未存");XtSmoke.settle(60);assertTrue(has(root,"保存 4 张"));
        press("已选");XtSmoke.settle(60);assertEquals(4,grid().getCount());
        press("清空");XtSmoke.settle(60);
        press("筛选");XtSmoke.settle(110);button(DialogInterface.BUTTON_NEUTRAL);
        assertEquals(7,grid().getCount());
        press("筛选");XtSmoke.settle(110);
        XtSmoke.press(popup().getWindow().getDecorView(),"RAF");
        button(DialogInterface.BUTTON_POSITIVE);
        assertEquals(1,grid().getCount());assertTrue(has(root,"DSCF0006.RAF"));
        System.out.println("PASS grouped dates, JPEG/RAF filtering, selection across filters, reset");
    }

    @Test public void disconnectQueueUsesIdentityNotPosition()throws Exception{
        connect();
        input(5,new InputStream(){
            public int read() throws IOException{throw new java.net.SocketException("camera offline");}
        });
        tap(0);tap(1);tap(2);press("保存 3 张");
        waitText("本次已存 1 张");waitText("待续传 2 张");
        assertNull(grid());
        assertEquals(Collections.singletonList("DSCF0006.JPG"),album.published);
        assertEquals(Collections.singletonList(2L),album.deleted);
        card.shift=1;card.changed=true;
        connect();waitText("待续传 2 张");
        assertTrue(has(root,"已存 1 张"));
        press("核对并续传");XtSmoke.settle(120);
        assertTrue(has(popup().getWindow().getDecorView(),"已匹配 1 张"));
        button(DialogInterface.BUTTON_NEUTRAL);
        assertEquals(1,grid().getCount());
        assertTrue(has(root,"DSCF0004.JPG"));assertFalse(has(root,"DSCF0005.JPG"));
        press("保存 1 张");waitText("已存 2 张");waitText("待续传 1 张");
        assertEquals(Arrays.asList("DSCF0006.JPG","DSCF0004.JPG"),album.published);
        assertArrayEquals(data,writes.get(0).toByteArray());assertArrayEquals(data,writes.get(2).toByteArray());
        press("断开");card.changed=false;connect();press("核对并续传");XtSmoke.settle(100);
        button(DialogInterface.BUTTON_POSITIVE);waitText("已存 3 张");
        assertFalse(has(root,"待续传"));
        assertEquals(Arrays.asList("DSCF0006.JPG","DSCF0004.JPG","DSCF0005.JPG"),album.published);
        String logs=a.getSharedPreferences("diagnostics_v1",Context.MODE_PRIVATE).getString("rows","");
        assertTrue(logs.contains("RESUME"));
        for(String secret:new String[]{"gallerycard","DSCF","media/","offline","content://","DCIM"})assertFalse(logs,logs.contains(secret));
        System.out.println("PASS disconnect on #2, delete partial, shift handles, reject changed same-name photo, review and resume");
    }

    @Test public void detailActionOnlySavesThisPhoto()throws Exception{
        connect();tap(0);
        GridView g=grid();
        g.getOnItemLongClickListener().onItemLongClick(g,g.getChildAt(2),2,g.getItemIdAtPosition(2));
        XtSmoke.settle(90);
        AlertDialog detail=popup();
        Button direct=detail.getButton(DialogInterface.BUTTON_NEUTRAL);
        assertTrue(direct.performClick());
        waitFor(()->"保存这张".contentEquals(direct.getText()));
        assertTrue(direct.performClick());waitText("本次已存 1 张");
        assertEquals(Collections.singletonList("DSCF0004.JPG"),album.published);
        assertTrue(has(root,"保存 1 张到相册"));
        press("已选");XtSmoke.settle(60);assertEquals(1,grid().getCount());
        assertTrue(has(root,"DSCF0006.JPG"));
        assertArrayEquals(data,writes.get(0).toByteArray());
        assertEquals(0,new File(a.getCacheDir(),"detail").listFiles().length);
        System.out.println("PASS direct detail save leaves the other selection intact");
    }

    @Test @Config(qualifiers="zh-rCN-w880dp-h400dp-land-xhdpi")
    public void transferAndFilterBannersLeaveRoomInLandscape()throws Exception{
        connect();input(6,new InputStream(){
            @Override public int read()throws IOException{throw new IOException("unmounted test card");}
        });
        tap(0);press("保存 1 张");waitText("待续传 1 张");
        button(DialogInterface.BUTTON_POSITIVE);press("清空");
        press("筛选");XtSmoke.settle(90);
        XtSmoke.press(popup().getWindow().getDecorView(),"JPEG");
        button(DialogInterface.BUTTON_POSITIVE);
        assertTrue(has(root,"待续传 1 张"));assertTrue(has(root,"JPEG"));
        assertTrue(grid().getHeight()>=a.getResources().getDisplayMetrics().density*100);
        assertTrue(grid().getChildCount()>0);
        tap(0);assertTrue(has(root,"保存 1 张到相册"));
        System.out.println("PASS landscape: concurrent pending and filter banners leave a selectable grid");
    }

    @Test public void savedAndDeletedAndCleared()throws Exception{
        card.unknown=true;connect();press("选未存");XtSmoke.settle(80);
        assertTrue(has(root,"保存 5 张"));assertTrue(has(root,"信息不足"));
        press("清空");tap(0);tap(1);press("保存 2 张");waitText("已存 2 张");press("断开");
        connect();waitText("已存 2 张");press("选未存");XtSmoke.settle(80);
        assertTrue(XtSmoke.dump(root),has(root,"保存 3 张"));press("清空");
        press("筛选");XtSmoke.settle(80);
        View dialog=popup().getWindow().getDecorView();
        for(TextView t:XtSmoke.texts(dialog))if(t instanceof CheckBox)t.performClick();
        button(DialogInterface.BUTTON_POSITIVE);assertEquals(4,grid().getCount());
        assertFalse(has(root,"DSCF0006.JPG"));press("断开");
        album.visible.remove(1L);
        connect();waitText("已存 1 张");press("选未存");XtSmoke.settle(80);
        assertTrue(has(root,"保存 4 张"));press("清空");press("断开");
        press("传图管理");XtSmoke.settle(150);choose(2);button(DialogInterface.BUTTON_POSITIVE);XtSmoke.settle(120);
        assertEquals(Collections.singleton(2L),album.visible);assertTrue(album.deleted.isEmpty());
        connect();press("选未存");XtSmoke.settle(80);assertTrue(has(root,"保存 5 张"));
        System.out.println("PASS recheck MediaStore, manual deletion, unknown timestamp, local history clear without deleting any image");
    }
}

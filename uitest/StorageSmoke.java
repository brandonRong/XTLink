package cn.xtlink.camera;

import android.app.*;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.hardware.usb.UsbDevice;
import android.mtp.*;
import org.robolectric.shadow.api.Shadow;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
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
public class StorageSmoke {
    static final Uri TREE=DocumentsContract.buildTreeDocumentUri("moviecard","DCIM");
    public static class Card extends TestScreen.Sink {
        final byte[][] data=new byte[3][];
        String[] names={"DSCF1003.MOV","DSCF1002.mp4","DSCF1001.MOV"};
        void populate()throws Exception{
            byte[] payload=new byte[1024*1024+601];
            new Random(911).nextBytes(payload);
            byte[] media=MediaTest.atom("mdat",payload.length+8,payload);
            byte[] moov=MediaTest.atom("moov",16,new byte[8]);
            data[0]=MediaTest.join(MediaTest.atom("ftyp",16,MediaTest.ascii("qt  2026")),media,moov);
            data[1]=MediaTest.join(MediaTest.atom("ftyp",16,MediaTest.ascii("isom2026")),moov,media);
            data[2]=Arrays.copyOf(data[1],data[1].length-80);
        }
        @Override public Cursor query(Uri u,String[] columns,String sel,String[] args,String sort){
            MatrixCursor cursor=new MatrixCursor(columns);
            if(u.getPath().endsWith("/children")){
                for(int i=0;i<data.length;i++)cursor.addRow(new Object[]{"m"+i,names[i],
                        i==1?"video/mp4":"video/quicktime",data[i].length,1722211210000L-i*60000});
                cursor.addRow(new Object[]{"a","OTHER.TXT","text/plain",109L,1722211210000L});
            }
            return cursor;
        }
        @Override public ParcelFileDescriptor openFile(Uri u,String mode)throws FileNotFoundException{
            assertEquals("r",mode);throw new FileNotFoundException("no thumbnail service");
        }
        @Override public Uri insert(Uri u,ContentValues values){throw new AssertionError("card write");}
        @Override public int delete(Uri u,String s,String[] args){throw new AssertionError("card delete");}
        @Override public int update(Uri u,ContentValues v,String s,String[] args){throw new AssertionError("card change");}
    }
    @Test public void videoPublishing()throws Exception{
        try(ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();View root=a.getWindow().getDecorView();insets(a);
            Card card=Robolectric.setupContentProvider(Card.class,"moviecard");card.populate();
            TestScreen.Sink sink=Robolectric.setupContentProvider(TestScreen.Sink.class,"media");
            click(root,"读卡器导入");
            ShadowActivity.IntentForResult launch=Shadows.shadowOf(a).getNextStartedActivityForResult();
            List<ByteArrayOutputStream> written=new ArrayList<>();
            for(int i=0;i<3;i++){
                ShadowContentResolver r=Shadows.shadowOf(a.getContentResolver());
                r.registerInputStream(DocumentsContract.buildDocumentUriUsingTree(TREE,"m"+i),new ByteArrayInputStream(card.data[i]));
                ByteArrayOutputStream out=new ByteArrayOutputStream();written.add(out);
                r.registerOutputStream(Uri.parse("content://media/external_primary/video/media/"+(i+1)),out);
            }
            Shadows.shadowOf(a).receiveResult(launch.intent,Activity.RESULT_OK,new Intent().setData(TREE));
            waitFor(root,()->has(root,"DSCF1001.MOV"));
            click(root,"筛选");click(popup().getWindow().getDecorView(),"视频");yes();
            GridView grid=first(root,GridView.class);assertEquals(3,grid.getCount());
            click(root,"选本屏");waitFor(root,()->has(root,"保存 3 项"));
            click(root,"保存 3 项");
            waitFor(root,()->sink.deleted.contains(3) && has(root,"保存 1 项"));
            assertEquals(new HashSet<>(Arrays.asList(1,2)),sink.published);
            assertEquals(Collections.singleton(3),sink.deleted);
            for(int i=0;i<2;i++){
                assertArrayEquals(card.data[i],written.get(i).toByteArray());
                ContentValues v=sink.opened.get(i);
                assertEquals("Movies/XTLink",v.getAsString("relative_path"));
                assertEquals(i==0?"video/quicktime":"video/mp4",v.getAsString("mime_type"));
            }
            assertEquals(1,((XTLink)a.getApplication()).imports.count(false));
            yes();a.end("关闭",false);
            System.out.println("PASS card MOV/MP4, published correct collection and bytes, truncated movie removed and queued");
        }
    }
    @Test public void cardsAndShift()throws Exception{
        try(ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();XTLink app=(XTLink)a.getApplication();
            Photo one=p(1,1,"DSCF1001.JPG",10),two=p(2,2,"DSCF1001.JPG",10);
            PhotoCatalog db=new PhotoCatalog(null,"test",Arrays.asList(one,two),app.imports);
            db.inspect(one);db.inspect(two);
            assertNotEquals(one.key,two.key);
            PhotoCatalog.Filter filter=new PhotoCatalog.Filter();filter.slot=2;
            assertFalse(db.fits(one,filter));assertTrue(db.fits(two,filter));
            new FilterDialog(a,db,filter,f->assertEquals(1,f.slot)).show();settle(180);
            AlertDialog filterUi=popup();
            click(filterUi.getWindow().getDecorView(),"卡 2");item("卡 1");
            assertTrue(has(filterUi.getWindow().getDecorView(),"卡 1"));
            assertTrue(filterUi.getButton(DialogInterface.BUTTON_POSITIVE).performClick());settle(65);
            Photo newHead=p(1,1,"DSCF1002.JPG",11),moved=p(2,1,"DSCF1001.JPG",10);
            moved.identify("test");newHead.identify("test");
            assertEquals(Collections.singletonList(newHead),Watch.delta(Collections.singletonList(one),Arrays.asList(newHead,moved),false));
            try{Watch.delta(Collections.singletonList(one),Collections.singletonList(two),false);fail();}
            catch(IOException noOverlap){}
            System.out.println("PASS identical names on two storages, filter choice, shifted handle, no overlap stops watch");
        }
    }
    @Implements(MtpDevice.class)
    public static class Reader{
        static final byte[] FILE=new byte[2*1024*1024+21];
        static boolean changed;
        static int calls,limit=333333;
        @Implementation protected int[] getStorageIds(){return new int[]{1,2};}
        @Implementation protected int[] getObjectHandles(int storage,int format,int parent){
            return parent==-1?new int[0]:new int[]{10+storage};
        }
        @Implementation protected MtpObjectInfo getObjectInfo(int handle){
            return new MtpObjectInfo.Builder().setStorageId(handle-10).setName("DSCF5511.JPG")
                    .setFormat(MtpConstants.FORMAT_EXIF_JPEG).setParent(4)
                    .setCompressedSize(FILE.length).setDateCreated(changed?2000:1000).build();
        }
        @Implementation protected boolean importFile(int handle,ParcelFileDescriptor target){return false;}
        @Implementation protected long getPartialObject(int handle,long offset,long size,byte[] b){
            int n=(int)Math.min(Math.min(size,FILE.length-offset),limit);
            if(n>0)System.arraycopy(FILE,(int)offset,b,0,n);
            calls++;return n;
        }
        @Implementation protected void close(){}
    }
    @Test @Config(shadows=Reader.class) public void usbRatingAcrossShortReads()throws Exception{
        byte[] header=MediaTest.rated(5,java.nio.ByteOrder.LITTLE_ENDIAN);
        System.arraycopy(header,0,Reader.FILE,0,header.length);
        Reader.calls=0;Reader.changed=false;Reader.limit=27;
        try(UsbCamera camera=new UsbCamera(null,Shadow.newInstanceOf(UsbDevice.class))){
            Photo p=camera.list().get(0);camera.inspect(p);
            byte[] result=camera.header(p,header.length);
            assertEquals(5,FujiRating.read(result));
            assertArrayEquals(header,result);assertTrue(Reader.calls>1);
            System.out.println("PASS USB rating spans multiple short MTP reads, exact header");
        }finally{Reader.limit=333333;}
    }
    @Test @Config(shadows=Reader.class) public void usbBlockFallback()throws Exception{
        new Random(97).nextBytes(Reader.FILE);Reader.calls=0;Reader.changed=false;
        try(UsbCamera camera=new UsbCamera(null,Shadow.newInstanceOf(UsbDevice.class))){
            List<Photo> list=camera.list();assertEquals(2,list.size());
            assertEquals(1,list.get(0).slot);assertEquals(2,list.get(1).slot);
            Photo p=list.get(1);camera.inspect(p);assertEquals(2,p.storage);
            assertArrayEquals(Arrays.copyOf(Reader.FILE,32),camera.header(p,32));
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            camera.download(p,bytes);assertTrue(Reader.calls>6);
            assertArrayEquals(Reader.FILE,bytes.toByteArray());
            Reader.changed=true;bytes.reset();
            try{camera.download(p,bytes);fail();}catch(IOException expected){assertEquals(0,bytes.size());}
            System.out.println("PASS two USB storage IDs, nonseekable import refused, short MTP blocks, reject changed object");
        }
    }
    Photo p(int handle,int slot,String name,long time){
        Photo p=new Photo(handle);p.slot=slot;p.storage=slot;p.time=time;p.name=name;return p;
    }
}

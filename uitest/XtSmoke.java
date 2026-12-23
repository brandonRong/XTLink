import android.app.*;
import android.net.Uri;
import android.database.*;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import java.io.*;
import android.view.*;
import android.widget.*;
import android.os.Build;
import android.content.*;
import android.net.ConnectivityManager;
import cn.xtlink.camera.MainActivity;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.*;
import org.robolectric.android.controller.ActivityController;
import java.util.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, qualifiers="zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class XtSmoke {
 static List<TextView> texts(View parent) {
  List<TextView> ret = new ArrayList<>();
  if (parent.getVisibility()!=View.VISIBLE) return ret;
  if(parent instanceof TextView) ret.add((TextView)parent);
  if(parent instanceof ViewGroup){
    ViewGroup group=(ViewGroup)parent;
    for(int i=0;i<group.getChildCount();++i) ret.addAll(texts(group.getChildAt(i)));
  }
  return ret;
 }
 static String dump(View root) {
  StringBuilder s=new StringBuilder();
  for(TextView t : texts(root)) {
    s.append(t.hasOnClickListeners() ? " + " : "   ").append(t.getText()).append(" [").append(t.getWidth()).append("x").append(t.getHeight()).append("]\n");
  }
  System.out.println(s.toString());
  return s.toString();
 }
 static void press(View root,String title){
   for(TextView t:texts(root)) if(t.getText().toString().contains(title)&&t.hasOnClickListeners()){
     Assert.assertTrue(t.isEnabled());
     Assert.assertTrue(t.performClick());
     ShadowLooper.idleMainLooper(); return;
   }
   Assert.fail("missing control "+title);
 }
 @Test public void photoAndAttributionAvailableOffline() throws Exception {
   try(ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
     MainActivity a=c.get();
     View home=a.getWindow().getDecorView();
     ArrayList<View> photos=new ArrayList<>();
     home.findViewsWithText(photos,"银色富士 X-T3 相机实拍",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
     Assert.assertEquals(1,photos.size());
     ImageView photo=(ImageView)photos.get(0);
     Assert.assertNotNull(photo.getDrawable());
     Assert.assertEquals(1280,photo.getDrawable().getIntrinsicWidth());
     Assert.assertEquals(854,photo.getDrawable().getIntrinsicHeight());
     press(home,"使用帮助");
     AlertDialog help=(AlertDialog)ShadowDialog.getLatestDialog();
     help.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
     ShadowLooper.idleMainLooper();
     Dialog credit=ShadowDialog.getLatestDialog();
     Assert.assertTrue(credit.isShowing());
     String info=dump(credit.getWindow().getDecorView());
     Assert.assertTrue(info.contains("Raphaell77") && info.contains("CC BY-SA 4.0"));
     Assert.assertNull(Shadows.shadowOf(a).getNextStartedActivity());
   }
 }
 @Test public void offline() throws Exception {
   Shadows.shadowOf((ConnectivityManager)RuntimeEnvironment.getApplication().getSystemService(Context.CONNECTIVITY_SERVICE)).clearAllNetworks();
   try (ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
    MainActivity a=c.get();
    Assert.assertEquals("cn.xtlink.camera",a.getPackageName());
    ShadowLooper.idleMainLooper();
    View root=a.getWindow().getDecorView();
    String start=dump(root);coord(root);for(TextView t:texts(root))if (t.hasOnClickListeners()) coord(t);
    Assert.assertTrue(start.contains("X-T3"));
    Assert.assertTrue(start.contains("连接 X-T3"));
    Assert.assertTrue(start.contains("读卡器导入"));
    Assert.assertFalse(start.contains("激活"));
    press(root,"使用帮助");
    Dialog d=ShadowDialog.getLatestDialog();
    Assert.assertTrue(d.isShowing());
    Assert.assertTrue(dump(d.getWindow().getDecorView()).contains("无线通信"));
    ((AlertDialog)d).getButton(DialogInterface.BUTTON_POSITIVE).performClick();
    ShadowLooper.idleMainLooper();
    Assert.assertFalse(d.isShowing());
    press(root,"USB 直连");
    Assert.assertTrue(dump(root).contains("未识别到 USB"));
    press(root,"连接 X-T3");
    Assert.assertEquals("android.settings.panel.action.WIFI",Shadows.shadowOf(a).getNextStartedActivity().getAction());
    Assert.assertTrue(dump(root).contains("取消等待"));
    press(root,"取消等待");
    Assert.assertTrue(dump(root).contains("已取消连接"));
    press(root,"读卡器导入");
    Assert.assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE,Shadows.shadowOf(a).getNextStartedActivity().getAction());
   }
 }
 public static class Card extends ContentProvider {
    int reads;
    File f;
    public boolean onCreate(){
      try {
       f=new File(getContext().getCacheDir(), "test-photo.jpg");
       java.awt.image.BufferedImage bmp=new java.awt.image.BufferedImage(120,80,java.awt.image.BufferedImage.TYPE_INT_RGB);
       javax.imageio.ImageIO.write(bmp,"jpg",f);
       return true;
      }catch(IOException e){throw new AssertionError(e);}
    }
    public Cursor query(Uri uri,String[] cols,String selection,String[] args,String sort) {
      MatrixCursor cursor=new MatrixCursor(cols);
      if(uri.getPath().endsWith("/children")){
        String h=DocumentsContract.getDocumentId(uri);
        if("DCIM".equals(h))cursor.addRow(new Object[]{"100FUJI","100FUJI",DocumentsContract.Document.MIME_TYPE_DIR,0L,0L});
        if("100FUJI".equals(h)){
          for(int i=1;i<=6;i++)cursor.addRow(new Object[]{"p"+i,"DSCF000"+i+".JPG","image/jpeg",f.length(),1700552090000L+i*1000L});
          cursor.addRow(new Object[]{"skipped","IGNORED.TXT","text/plain",0L,0L});
        }
      }
      ++reads;
      return cursor;
    }
    public String getType(Uri uri){return "image/jpeg";}
    public Uri insert(Uri uri,ContentValues values){throw new AssertionError("card insert");}
    public int update(Uri uri,ContentValues v,String s,String[] args){throw new AssertionError("card update");}
    public int delete(Uri uri,String s,String[] args){throw new AssertionError("card delete");}
    public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException{
      if(!"r".equals(mode))throw new AssertionError("card write");
      return ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY);
    }
 }
 static void settle(int ms)throws Exception{
   long stop=System.nanoTime()+ms*1000000L;
   do{ShadowLooper.idleMainLooper(20,java.util.concurrent.TimeUnit.MILLISECONDS); Thread.sleep(10);}while(stop>System.nanoTime());
 }
 @Test public void fakeCard() throws Exception {
    try (ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
      MainActivity a=c.get();
      Card card=Robolectric.setupContentProvider(Card.class,"testcard");
      AlbumSink sink=Robolectric.setupContentProvider(AlbumSink.class,"media");
      View root=a.getWindow().getDecorView();
      press(root,"读卡器导入");
      org.robolectric.shadows.ShadowActivity.IntentForResult launched=Shadows.shadowOf(a).getNextStartedActivityForResult();
      Assert.assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE,launched.intent.getAction());
      Uri u=DocumentsContract.buildTreeDocumentUri("testcard","DCIM");
      ShadowContentResolver resolver=Shadows.shadowOf(a.getContentResolver());
      java.io.ByteArrayOutputStream[] outputs={new ByteArrayOutputStream(),new ByteArrayOutputStream()};
      for(int i=1;i<=6;i++)resolver.registerInputStream(DocumentsContract.buildDocumentUriUsingTree(u,"p"+i),new ByteArrayInputStream(java.nio.file.Files.readAllBytes(card.f.toPath())));
      for(int i=1;i<=2;i++)resolver.registerOutputStream(Uri.parse("content://media/external_primary/images/media/"+i),outputs[i-1]);
      Shadows.shadowOf(a).receiveResult(launched.intent,Activity.RESULT_OK,new Intent().setData(u));
      settle(500);
      String gallery=dump(root);
      Assert.assertEquals(2,card.reads);
      Assert.assertFalse(gallery.contains("未识别到"));
      Assert.assertFalse(gallery.contains("IGNORED.TXT"));
      Assert.assertTrue(gallery.contains("DSCF0006.JPG"));
      GridView g=grid(root);
      Assert.assertNotNull(g);
      Assert.assertEquals(6,g.getCount());Assert.assertEquals(6,g.getChildCount());Assert.assertEquals(3,g.getNumColumns());
      coord(g);coord(g.getChildAt(0));coord(g.getChildAt(5));
      for(TextView t:texts(root))if(t.hasOnClickListeners())coord(t);
      Assert.assertTrue(g.getChildAt(0).getContentDescription().toString().contains("DSCF0006.JPG"));
      press(root,"反向");settle(70);Assert.assertTrue(g.getChildAt(0).getContentDescription().toString().contains("DSCF0001.JPG"));
      press(root,"选本屏");
      long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(4);
      while(texts(root).stream().anyMatch(t->"取消读取".contentEquals(t.getText())) && System.nanoTime()<deadline)settle(20);
      Assert.assertTrue(dump(root).contains("保存 6 张"));
      press(root,"清空");settle(50);
      for(int i:new int[]{0,3}){g.performItemClick(g.getChildAt(i),i,g.getItemIdAtPosition(i));settle(40);}
      press(root,"保存 2 张");
      settle(450);String result=dump(root);
      System.out.println("Toast "+ShadowToast.getTextOfLatestToast()); Assert.assertTrue(result.contains("已存 2 张"));
      Assert.assertEquals(Arrays.asList("DSCF0001.JPG","DSCF0004.JPG"),sink.published);
      for(int i=1;i<=2;i++)Assert.assertArrayEquals(java.nio.file.Files.readAllBytes(card.f.toPath()),outputs[i-1].toByteArray());
      press(root,"断开");settle(40);
      Assert.assertTrue(dump(root).contains("已保存 2 张照片"));
    }
 }
 public static class AlbumSink extends Card {
    public int delete(Uri uri,String s,String[] args){System.out.println("undo pending "+uri);return 1;} ArrayList<String> pending=new ArrayList<>(),published=new ArrayList<>();
    public Uri insert(Uri uri,ContentValues values){
      Assert.assertEquals("Pictures/XTLink",values.getAsString("relative_path"));
      Assert.assertEquals(Integer.valueOf(1),values.getAsInteger("is_pending"));
      pending.add(values.getAsString("_display_name"));
      return ContentUris.withAppendedId(uri,pending.size());
    }
    public int update(Uri uri,ContentValues v,String s,String[] args){
      Assert.assertEquals(Integer.valueOf(0),v.getAsInteger("is_pending"));
      published.add(pending.get((int) ContentUris.parseId(uri)-1));return 1;
    }
    public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException{
      return ParcelFileDescriptor.open(output((int) ContentUris.parseId(u)),ParcelFileDescriptor.MODE_CREATE|ParcelFileDescriptor.MODE_WRITE_ONLY|ParcelFileDescriptor.MODE_TRUNCATE);
    }
    File output(int i){return new File(getContext().getCacheDir(),"received"+i+".jpg");}
 }
 static GridView grid(View v) {
   if(v instanceof GridView)return (GridView)v;
   if(v instanceof ViewGroup){
     ViewGroup g=(ViewGroup)v;
     for(int i=0;i<g.getChildCount();i++){GridView r=grid(g.getChildAt(i));if(r!=null)return r;}
   }
   return null;
 }
 static void coord(View v){ int[] p=new int[2];v.getLocationOnScreen(p);System.out.println("LAYOUT "+(v instanceof TextView?((TextView)v).getText():v.getClass().getSimpleName())+" @ "+p[0]+","+p[1]+" size "+v.getWidth()+"x"+v.getHeight());}
}

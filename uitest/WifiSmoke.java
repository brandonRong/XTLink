import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.*;
import android.net.Network;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.content.Context;
import android.view.*;
import android.widget.*;
import cn.xtlink.camera.MainActivity;
import android.net.Uri;
import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.*;
import javax.net.SocketFactory;


@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, qualifiers="zh-rCN-w360dp-h800dp-xhdpi",shadows={WifiSmoke.CameraRoute.class,WifiSmoke.Routes.class})
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class WifiSmoke {
    static Network wifi, mobile;static boolean joined;
    static Channels route;
    @Implements(Network.class)
    public static class CameraRoute {
       @RealObject Network network;
       @Implementation protected SocketFactory getSocketFactory(){
         if(network!=wifi || route==null) throw new AssertionError("Unexpected network");
         return route;
       }
    }
    @Implements(ConnectivityManager.class)
    public static class Routes {
       @Implementation protected Network getActiveNetwork(){return mobile;}
       @Implementation protected Network[] getAllNetworks(){return joined?new Network[]{mobile,wifi}:new Network[]{mobile};}
       @Implementation protected NetworkCapabilities getNetworkCapabilities(Network n){
        if(n==mobile)return new NetworkCapabilities.Builder().addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED).build();
        if(n==wifi)return new NetworkCapabilities.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build();
        return null;
       }
       @Implementation protected LinkProperties getLinkProperties(Network n){
          LinkProperties lp=new LinkProperties();
          lp.addLinkAddress(new LinkAddress(n==wifi?"192.168.0.109/24":"10.10.10.1/24"));return lp;
       }
    }
    static byte[] jpeg(int width,int height) throws Exception {
      java.awt.image.BufferedImage image=new java.awt.image.BufferedImage(width,height,java.awt.image.BufferedImage.TYPE_INT_RGB);
      java.util.Random rnd=new java.util.Random(42);
      for(int y=0;y<height;y++)for(int x=0;x<width;x++) image.setRGB(x,y,rnd.nextInt());
      ByteArrayOutputStream b=new ByteArrayOutputStream();
      javax.imageio.ImageIO.write(image,"jpg",b);
      return b.toByteArray();
    }
    static byte[] FILE, PREVIEW;
    private static final String NAME="DSCF2739.JPG",WHEN="20240809T140114";
    private static final InetAddress LOOPBACK=InetAddress.getLoopbackAddress();
    private static final int MIB=1048576;
    static final class Channels extends SocketFactory implements Closeable {
       final ServerSocket event,preview,listen;
       final java.util.List<Integer> attempts=new java.util.concurrent.CopyOnWriteArrayList<>();
       volatile int thumbs,infos,downloads,blocks;
       volatile CountDownLatch metadataGate;
       ServerSocket open()throws IOException{ServerSocket s=new ServerSocket(0,1,LOOPBACK);s.setSoTimeout(6000);return s;}
       Channels()throws IOException{event=open();preview=open();listen=open();}
       @Override public Socket createSocket() {
         return new Socket(){
           @Override public void connect(SocketAddress addr,int timeout)throws IOException {
              InetSocketAddress a=(InetSocketAddress)addr;
              int p=a.getPort();
              check(p==55740 || p==55741 || p==55742,"wrong port");
              check(p==55740 ? a.getAddress().getHostAddress().equals("192.168.0.1") : a.getAddress().isLoopbackAddress(),"wrong target");
              attempts.add(p);
              ServerSocket reply=p==55740?listen:p==55741?event:preview;
              if(!reply.getInetAddress().isLoopbackAddress()) throw new AssertionError("not loopback");
              super.connect(reply.getLocalSocketAddress(),timeout);
           }
         };
       }
       public Socket createSocket(String h,int p){throw new AssertionError();}
       public Socket createSocket(String h,int p,InetAddress l,int lp){throw new AssertionError();}
       public Socket createSocket(InetAddress h,int p){throw new AssertionError();}
       public Socket createSocket(InetAddress h,int p,InetAddress l,int lp){throw new AssertionError();}
       public void close()throws IOException{listen.close();event.close();preview.close();}
    }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static ByteBuffer little(int n) {
        return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static ByteBuffer packet(InputStream in) throws IOException {
        DataInputStream data = new DataInputStream(in);
        int n = Integer.reverseBytes(data.readInt());
        check(n >= 8 && n <= 128, "unexpected outgoing length " + n);
        ByteBuffer b = little(n);
        data.readFully(b.array(), 4, n - 4);
        b.position(4);
        return b;
    }

    private static void write(OutputStream out, byte[] frame) throws IOException {
        out.write(frame, 0, 3);
        out.write(frame, 3, 6);
        for (int off = 9; off < frame.length; off += 15739)
            out.write(frame, off, Math.min(15739, frame.length - off));
    }

    private static byte[] info(int size,String name,String when,boolean dimensions) {
        ByteBuffer b = little(120);
        b.putInt(0x10000001).putShort((short)0x3801).putShort((short)0).putInt(size);
        if(dimensions){b.putInt(26,6240);b.putInt(30,4160);}
        b.position(52);
        for (String s : new String[]{name, when}) {
            b.put((byte)(s.length() + 1)).put(s.getBytes(StandardCharsets.UTF_16LE)).putShort((short)0);
        }
        return b.array();
    }

    enum Scenario { GALLERY, LEGACY, BAD_ID, SHORT_DATA, CANCEL, BLE, VIEW_ONLY, LARGE, RESIZED, CHANGED, MANY, WAIT_INFO }

    static void serve(Socket socket, Channels channels, Scenario scenario,
                              CountDownLatch waiting) throws Exception {
        socket.setSoTimeout(scenario==Scenario.LARGE || scenario==Scenario.MANY?12000:6000);
        socket.setTcpNoDelay(true);
        InputStream in = socket.getInputStream();
        OutputStream out = socket.getOutputStream();
        for (int attempt = 0; ; ++attempt) {
            ByteBuffer hello = packet(in);
            check(hello.capacity() == 82 && hello.getInt() == 1, "init header");
            check(hello.getInt() == 0x8f53e4f2 && hello.getInt() == 0x5d48a5ad, "init marker");
            check(new String(hello.array(), 28, 14, StandardCharsets.UTF_16LE).equals("XT Link"), "client name");
            if (scenario == Scenario.GALLERY && attempt == 0) {
                write(out, little(12).putInt(12).putInt(5).putInt(0x2019).array());
            } else {
                write(out, little(68).putInt(68).putInt(2).array());
                break;
            }
        }
        int polls = 0, viewId = 0, offset = 0, primed = 0;
        int mode = scenario == Scenario.LEGACY ? 2 : 6;
        boolean accurate = false, requested = false, done = false;
        boolean busy = scenario == Scenario.GALLERY;
        Socket aux = null, video = null;
        try {
            for (int t = 1; !done; ++t) {
                ByteBuffer b = packet(in);
                check(b.getShort() == 1, "not a PTP command");
                int op = b.getShort() & 65535;
                check(b.getInt() == t, "nonsequential transaction");
                int arg = b.hasRemaining() ? b.getInt() : 0;
                byte[] data = null;
                int rc = 0x2001;
                switch (op) {
                    case 0x1002:
                        check(t == 1 && arg == 1, "first session transaction");
                        if (scenario == Scenario.BAD_ID) {
                            write(out, little(12).putInt(12).putInt(0x20010003).putInt(t + 1).array());
                            check(in.read() == -1, "client accepted another transaction");
                            return;
                        }
                        if (scenario == Scenario.CANCEL) {
                            waiting.countDown();
                            check(in.read() == -1, "pending session not cancelled");
                            return;
                        }
                        break;
                    case 0x1015:
                        if (arg == 0xd212) {
                            int state = polls++ == 0 ? 0 : mode;
                            data = little(14).putShort((short)2).putShort((short)0xdf00)
                                    .putInt(state).putShort((short)0xd222).putInt(scenario==Scenario.MANY?240:scenario==Scenario.WAIT_INFO?2:1).array();
                        } else if (arg == 0xdf25) data = little(4).putInt(4).array();
                        else if (arg == 0xdf24) data = little(4).putInt(0x2000a).array();
                        else if (arg == 0xdf22) data = little(4).putInt(5).array();
                        else if (arg == 0xd244) data = new byte[]{1};
                        else if (scenario == Scenario.BLE && arg==0xdf28) data=little(4).putInt(1).array();
                        else if (mode==20 && arg==0xd22b) data=new byte[4];
                        else if (mode==20 && arg==0xd620) data=little(4).putInt(1).array();
                        else if (mode==20 && arg==0xd621) data=little(8).putInt(1).putInt(1).array();
                        else throw new AssertionError("unexpected property " + arg);
                        break;
                    case 0x9054: case 0x9055: case 0x9050: case 0x9053:
                        check(mode==20,"unexpected extended mode");break;
                    case 0x1016:
                        ByteBuffer v = packet(in);
                        check(v.getInt() == 0x10160002 && v.getInt() == t, "unpaired property data");
                        int width = v.remaining();
                        int value = width == 2 ? v.getShort() : v.getInt();
                        if(scenario==Scenario.BLE && arg==0xdf01){
                            check(value==20,"paired XApp profile must enter album directly");mode=20;break;
                        }
                        if(mode==20 && (arg==0xdf28 || arg==0xd226 || (arg==0xd227 && value==0 && !accurate)))break;
                        if (arg == 0xdf01) {
                            check(width == 2 && (value == 2 || value == 5 || value == 11), "client mode");
                            if (busy) { busy = false; rc = 0x2019; }
                            else if (value == 11) { check(viewId == -1, "remote not stopped"); mode = 11; }
                        } else if (arg == 0xdf00) check(value == 6 && width == 2, "camera state");
                        else if (arg == 0xdf24) check(value == 0x2000c && width == 4, "remote version");
                        else if (arg == 0xdf25 || arg == 0xdf22) check(value == 5 && width == 4, "gallery version");
                        else if (arg == 0xd227) {
                            check(width == 2 && value == (accurate ? 0 : 1), "size mode not restored");
                            accurate = value == 1;
                            primed = 0;
                        } else throw new AssertionError("unexpected write " + arg);
                        break;
                    case 0x902b: data = new byte[]{0, 0}; break;
                    case 0x101c:
                        check(arg == 0 && b.getInt() == 0, "remote session request");
                        viewId = t;
                        break;
                    case 0x1018:
                        check(arg == viewId && viewId > 0, "wrong remote transaction");
                        aux = channels.event.accept();
                        video = channels.preview.accept();
                        viewId = -1;
                        break;
                    case 0x1008:
                        check(mode == 11 || mode == 2 || mode==20, "not in gallery");
                        primed = arg;
                        channels.infos++;
                        if(scenario==Scenario.WAIT_INFO && arg==2){
                            check(in.read()==-1,"disconnect during information read must release the blocked socket");return;
                        }
                        if(channels.metadataGate!=null && arg==2)channels.metadataGate.await(5,TimeUnit.SECONDS);
                        if(scenario==Scenario.MANY)Thread.sleep(9);
                        String name=scenario==Scenario.MANY?String.format(java.util.Locale.US,"DSCF%04d.JPG",arg):NAME;
                        String when=scenario==Scenario.CHANGED && accurate?"20240809T140115":WHEN;
                        data=info(accurate ? FILE.length : 167936,name,when,scenario==Scenario.RESIZED);
                        break;
                    case 0x100a:
                        check(primed == arg, "thumbnail needs metadata first");
                        channels.thumbs++;
                        if (arg == 1 || scenario==Scenario.MANY) data = PREVIEW; else rc = 0x2010;
                        break;
                    case 0x101b:
                        check(accurate && primed == arg && arg == 1, "unprimed download");
                        requested = true;
                        int start = b.getInt(), n = b.getInt();
                        if(start==0)channels.downloads++;
                        channels.blocks++;
                        check(start == offset && n == Math.min(FILE.length - offset, MIB), "bad offset or size");
                        if (scenario == Scenario.SHORT_DATA && offset > 0) data = new byte[0];
                        else {
                            data = Arrays.copyOfRange(FILE, start, start + n);
                            offset += n;
                        }
                        break;
                    case 0x1003:
                        check(!accurate && (requested || scenario==Scenario.VIEW_ONLY || scenario==Scenario.CHANGED || scenario==Scenario.MANY), "download not cleaned up");
                        done = true;
                        break;
                    default: throw new AssertionError("unexpected command " + Integer.toHexString(op));
                }
                if (data != null) write(out, little(12 + data.length).putInt(12 + data.length)
                        .putShort((short)2).putShort((short)op).putInt(t).put(data).array());
                write(out, little(12).putInt(12).putShort((short)3).putShort((short)rc).putInt(t).array());
            }
            check(packet(in).getInt() == -1, "missing goodbye");
        } finally {
            if (aux != null) aux.close();
            if (video != null) video.close();
        }
    }


    static boolean has(View root,String text){
      for(TextView t:XtSmoke.texts(root))if(t.getText().toString().contains(text))return true;return false;
    }
    static void await(View root,String text,Future<?> peer)throws Exception{
       long limit=System.nanoTime()+6000000000L;
       while(!has(root,text) && System.nanoTime()<limit){
         if(peer.isDone())peer.get();
         XtSmoke.settle(30);
       }
       if(!has(root,text)){XtSmoke.dump(root);Assert.fail("Timed out for "+text);}
    }
    public static class Destination extends XtSmoke.AlbumSink {
      volatile int deleted;
      @Override public int delete(Uri uri,String where,String[] args){deleted++;Assert.assertEquals("content://media/external_primary/images/media/1",uri.toString());return 1;}
    }
    @Test public void importWithCellularDefault() throws Exception {checkTransfer(Scenario.GALLERY);}
    @Test public void resumeFromWifiPanelAndAbortShortFile() throws Exception {checkTransfer(Scenario.SHORT_DATA);}
    void checkTransfer(Scenario scenario) throws Exception {
      boolean complete=scenario==Scenario.GALLERY;
      joined=complete;
      wifi=new Network(842);mobile=new Network(843);
      FILE=jpeg(2048,1200); PREVIEW=jpeg(160,96);
      Assert.assertTrue(FILE.length>MIB);
      ExecutorService pool=Executors.newSingleThreadExecutor();
      try (Channels loops=new Channels()){
        route=loops;
        Assert.assertSame(loops,wifi.getSocketFactory());
        try(ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
           MainActivity a=c.get();
           ConnectivityManager cm=a.getSystemService(ConnectivityManager.class);
           Assert.assertSame(mobile,cm.getActiveNetwork());
           Assert.assertSame(mobile,cm.getAllNetworks()[0]);
           Assert.assertSame(loops,wifi.getSocketFactory());
           Assert.assertTrue(cm.getNetworkCapabilities(mobile).hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
           Assert.assertFalse(cm.getNetworkCapabilities(wifi).hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
           Destination images=Robolectric.setupContentProvider(Destination.class,"media");
           ByteArrayOutputStream target=new ByteArrayOutputStream();
           Shadows.shadowOf(a.getContentResolver()).registerOutputStream(Uri.parse("content://media/external_primary/images/media/1"),target);
           Future<Void> peer=pool.submit(()->{
             try(Socket s=loops.listen.accept()){
               Assert.assertTrue(s.getInetAddress().isLoopbackAddress());
               serve(s,loops,scenario,new CountDownLatch(1));
             }
             return null;
           });
           View root=a.getWindow().getDecorView();
           XtSmoke.press(root,"连接 X-T3");
           if(!complete){
             Assert.assertEquals(android.provider.Settings.Panel.ACTION_WIFI,Shadows.shadowOf(a).getNextStartedActivity().getAction());
             Assert.assertTrue(loops.attempts.isEmpty());
             c.pause().stop();
             joined=true;
             c.restart().start().resume().visible();
           }
           await(root,NAME,peer);
           XtSmoke.dump(root);
           Assert.assertNull(Shadows.shadowOf(a).getNextStartedActivity());
           Assert.assertEquals(Arrays.asList(55740,55741,55742),loops.attempts);
           GridView grid=XtSmoke.grid(root);
           Assert.assertEquals(1,grid.getCount());
           ImageView photo=(ImageView)((ViewGroup)grid.getChildAt(0)).getChildAt(0);
           Assert.assertNotNull("thumbnail decoded",photo.getDrawable());
           Assert.assertTrue(grid.getOnItemLongClickListener().onItemLongClick(grid,grid.getChildAt(0),0,grid.getItemIdAtPosition(0)));
           XtSmoke.settle(40);
           android.app.AlertDialog preview=(android.app.AlertDialog)ShadowDialog.getLatestDialog();
           Assert.assertTrue(preview.isShowing());
           Assert.assertTrue(has(preview.getWindow().getDecorView(),NAME));
           Assert.assertFalse(has(preview.getWindow().getDecorView(),"相机没有提供缩略图"));
           if(complete){
              preview.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick();
              XtSmoke.settle(50);
              grid.performItemClick(grid.getChildAt(0),0,grid.getItemIdAtPosition(0));
           } else {
              preview.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
           }
           XtSmoke.settle(80);
           XtSmoke.press(root,"保存 1 张");
           if(!complete){
             await(root,"本次已存 0 张",peer);
             XtSmoke.settle(50);
             android.app.AlertDialog error=(android.app.AlertDialog)ShadowDialog.getLatestDialog();
             Assert.assertTrue(error.isShowing());
             Assert.assertTrue(has(error.getWindow().getDecorView(),"传输暂停"));
             Assert.assertTrue(has(error.getWindow().getDecorView(),"相机传输数据长度不符"));
             Assert.assertTrue(has(root,"保存 1 张"));
             Assert.assertEquals(1,images.deleted);
             Assert.assertTrue(images.published.isEmpty());
             Assert.assertEquals(MIB,target.size());
             error.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();XtSmoke.settle(60);
             XtSmoke.press(root,"清空");XtSmoke.press(root,"断开");
             peer.get(2,TimeUnit.SECONDS);
             System.out.println("PASS WLAN panel resume, preview selection, truncated second block, pending item deleted, selection retained, clean disconnect");
             return;
           }
           await(root,"已存 1 张",peer);
           Assert.assertEquals(0,images.deleted);
           XtSmoke.dump(root);
           Assert.assertEquals(Arrays.asList(NAME),images.published);
           Assert.assertArrayEquals(FILE,target.toByteArray());
           XtSmoke.press(root,"断开");
           await(root,"已保存 1 张照片",peer);
           peer.get(2,TimeUnit.SECONDS);
           System.out.println("PASS cellular default, unvalidated Wi-Fi, 3 camera channels "+loops.attempts+" on loopback, thumbnail "+PREVIEW.length+" bytes and original "+FILE.length+" bytes match");
        }
      } finally {pool.shutdownNow();pool.awaitTermination(3,TimeUnit.SECONDS);route=null;}
    }
}

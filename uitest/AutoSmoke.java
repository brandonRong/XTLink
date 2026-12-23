import android.Manifest;
import android.app.AlertDialog;
import android.app.Application;
import android.app.Dialog;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.*;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import cn.xtlink.camera.MainActivity;
import cn.xtlink.camera.PairingStore;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.concurrent.*;
import javax.crypto.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.*;
import static org.junit.Assert.*;

/** Android 15 UI and BLE through the OS Wi-Fi approval boundary. All devices are synthetic. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, qualifiers="zh-rCN-w360dp-h800dp-xhdpi", instrumentedPackages={"cn.xtlink.camera"},
        shadows={AutoSmoke.Scanner.class, AutoSmoke.Camera.class, AutoSmoke.Link.class,
                 AutoSmoke.Routes.class, AutoSmoke.TestStore.class, AutoSmoke.NoSockets.class})
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class AutoSmoke {
    static final String BLE="06:00:11:22:33:44", AP="06:77:88:99:AA:BB";
    static final String NAME="32A1X-T332A1", SSID="FUJIFILM-X-T3-TEST";
    static final UUID INFO=UUID.fromString("117c4142-edd4-4c77-8696-dd18eebb770a");
    static final UUID XAPP=UUID.fromString("af854c2e-b214-458e-97e2-912c4ecf2cb8");
    static final UUID CCCD=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    static final byte[] SAMPLE={11,22,33,44};
    static SecretKey testKey;
    static BluetoothAdapter adapter;
    static ScanCallback scanning;
    static ConnectivityManager.NetworkCallback pending;
    static NetworkRequest request;
    static int scans, joins;
    static WifiSmoke.Channels loopback;
    static String model, serial;
    static final List<Link> sessions=new ArrayList<>();
    static Handler main;
    Application app;
    PairingStore store;

    // Only the AndroidKeyStore dependency is replaced, using an ephemeral, per-test key.
    @Implements(value=PairingStore.class, isInAndroidSdk=false)
    public static class TestStore {
        @Implementation public SecretKey key() {return testKey;}
    }

    @Implements(Network.class)
    public static class NoSockets {
        @Implementation protected javax.net.SocketFactory getSocketFactory() {
            if(loopback==null)throw new AssertionError("No simulated camera available");
            return loopback;
        }
    }
    @Implements(ConnectivityManager.class)
    public static class Routes {
        @Implementation protected Network[] getAllNetworks(){return new Network[0];}
        @Implementation protected Network getActiveNetwork(){return null;}
        @Implementation protected void requestNetwork(NetworkRequest target, ConnectivityManager.NetworkCallback cb,
                                                       Handler handler, int timeout) {
            assertNull("concurrent Wi-Fi requests",pending);
            assertSame(Looper.getMainLooper(),handler.getLooper());
            assertFalse(target.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
            assertTrue(target.hasTransport(NetworkCapabilities.TRANSPORT_WIFI));
            request=target; pending=cb; joins++;
        }
        @Implementation protected void unregisterNetworkCallback(ConnectivityManager.NetworkCallback cb){
            assertSame(pending,cb); pending=null;
        }
        @Implementation protected boolean bindProcessToNetwork(Network n){throw new AssertionError();}
    }
    @Implements(BluetoothLeScanner.class)
    public static class Scanner extends ShadowBluetoothLeScanner {
        @Implementation protected void startScan(List<ScanFilter> filters,ScanSettings settings,ScanCallback cb){
            assertTrue("pairing advert filtered out",filters.stream().anyMatch(f -> f.matches(advertised(2))));
            assertNull(scanning); scanning=cb; scans++;
        }
        @Implementation protected void stopScan(ScanCallback cb){assertSame(scanning,cb); scanning=null;}
    }
    @Implements(BluetoothDevice.class)
    public static class Camera extends ShadowBluetoothDevice {
        @RealObject BluetoothDevice device;
        @Implementation protected BluetoothGatt connectGatt(Context ctx,boolean auto,BluetoothGattCallback cb,int transport){
            assertFalse(auto);
            assertEquals(BluetoothDevice.TRANSPORT_LE,transport);
            assertEquals(BLE,device.getAddress());
            BluetoothGatt gatt=Shadow.newInstanceOf(BluetoothGatt.class);
            Link s=Shadow.extract(gatt);
            s.init(device,cb);
            sessions.add(s);
            main.post(() -> cb.onConnectionStateChange(gatt,0,BluetoothProfile.STATE_CONNECTED));
            return gatt;
        }
    }
    @Implements(BluetoothGatt.class)
    public static class Link {
        @RealObject BluetoothGatt gatt;
        BluetoothDevice device;
        BluetoothGattCallback callback;
        BluetoothGattCharacteristic state;
        final Map<UUID,BluetoothGattService> services=new HashMap<>();
        final Map<UUID,byte[]> values=new HashMap<>();
        final List<String> trace=new ArrayList<>();
        boolean subscribed, launched, busy, closed;
        void init(BluetoothDevice target,BluetoothGattCallback cb){
            device=target; callback=cb;
            UUID info=UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb");
            add(info,"00002a24-0000-1000-8000-00805f9b34fb",model);
            add(info,"00002a25-0000-1000-8000-00805f9b34fb",serial);
            UUID registration=UUID.fromString("91f1de68-dff6-466e-8b65-ff13b0f16fb8");
            add(registration,"aba356eb-9633-4e60-b73f-f52516dbd671",null);
            add(registration,"85b9163e-62d1-49ff-a6f5-054b4630d4a1",null);
            add(INFO,"49a12959-dfaa-4eb2-89ce-62548ad948f3",AP.replace(':','-'));
            add(UUID.fromString("4e941240-d01d-46b9-a5ea-67636806830b"),
                "bf6dc9cf-3606-4ec9-a4c8-d77576e93ea4",SSID);
            state=add(UUID.fromString("4c0020fe-f3b6-40de-acc9-77d129067b14"),
                      "a68e3f66-0fcc-4395-8d4c-aa980b5877fa","\0\0");
            state.addDescriptor(new BluetoothGattDescriptor(CCCD, BluetoothGattDescriptor.PERMISSION_WRITE));
            add(UUID.fromString("6514eb81-4e8f-458d-aa2a-e691336cdfac"),
                "600655e6-3637-42f1-8fb2-44efc5c63b13",null);
        }
        BluetoothGattCharacteristic add(UUID svc, String id, String text){
            BluetoothGattService service=services.computeIfAbsent(svc,
                key -> new BluetoothGattService(key,BluetoothGattService.SERVICE_TYPE_PRIMARY));
            int props=text==null ? BluetoothGattCharacteristic.PROPERTY_WRITE : BluetoothGattCharacteristic.PROPERTY_READ;
            if(id.startsWith("a68e"))props |= BluetoothGattCharacteristic.PROPERTY_INDICATE;
            BluetoothGattCharacteristic ch=new BluetoothGattCharacteristic(UUID.fromString(id),props,
                text==null ? BluetoothGattCharacteristic.PERMISSION_WRITE : BluetoothGattCharacteristic.PERMISSION_READ);
            service.addCharacteristic(ch);
            if(text!=null)values.put(ch.getUuid(),text.getBytes(StandardCharsets.UTF_8));
            return ch;
        }
        boolean post(String op,Runnable done){
            assertFalse("overlapping ATT operation: "+op,busy);
            assertFalse("GATT already closed",closed);
            trace.add(op);busy=true;
            main.post(() -> { busy=false; done.run(); });
            return true;
        }
        @Implementation protected BluetoothDevice getDevice(){return device;}
        @Implementation protected boolean discoverServices(){
            return post("discover",() -> callback.onServicesDiscovered(gatt,0));
        }
        @Implementation protected BluetoothGattService getService(UUID uuid){return services.get(uuid);}
        @Implementation protected List<BluetoothGattService> getServices(){return new ArrayList<>(services.values());}
        @Implementation protected boolean readCharacteristic(BluetoothGattCharacteristic ch){
            byte[] data=values.get(ch.getUuid());
            assertNotNull(data);
            return post(ch.getUuid().toString().substring(0,8),
                        () -> callback.onCharacteristicRead(gatt,ch,data.clone(),0));
        }
        @Implementation protected int writeCharacteristic(BluetoothGattCharacteristic ch,byte[] bytes,int type){
            assertEquals(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,type);
            String name=ch.getUuid().toString().substring(0,8);
            switch(name){
                case "aba356eb": assertArrayEquals(SAMPLE,bytes); break;
                case "85b9163e": assertEquals("XT Link",new String(bytes,StandardCharsets.UTF_8).trim()); break;
                case "600655e6":
                    assertTrue(subscribed);
                    assertArrayEquals(new byte[]{3,0},bytes);
                    assertFalse(launched);
                    launched=true;
                    break;
                default: fail("unexpected write "+name);
            }
            post(name,() -> callback.onCharacteristicWrite(gatt,ch,0));return 0;
        }
        @Implementation protected boolean setCharacteristicNotification(BluetoothGattCharacteristic ch,boolean on){
            assertSame(state,ch);subscribed=on;return true;
        }
        @Implementation protected int writeDescriptor(BluetoothGattDescriptor d,byte[] bytes){
            assertTrue(subscribed);
            assertSame(state,d.getCharacteristic());
            assertEquals(CCCD,d.getUuid());
            assertArrayEquals(BluetoothGattDescriptor.ENABLE_INDICATION_VALUE,bytes);
            post("CCCD",() -> callback.onDescriptorWrite(gatt,d,0));return 0;
        }
        void status(int value){
            byte[] data={(byte)value,(byte)(value>>>8)};
            values.put(state.getUuid(),data);
            callback.onCharacteristicChanged(gatt,state,data.clone());
            ShadowLooper.idleMainLooper();
        }
        @Implementation protected void disconnect(){}
        @Implementation protected void close(){closed=true;}
    }

    @Before public void setup()throws Exception {
        app=RuntimeEnvironment.getApplication();
        main=new Handler(Looper.getMainLooper());
        testKey=KeyGenerator.getInstance("AES").generateKey();
        store=new PairingStore(app);
        assertSame(testKey,store.key());
        sessions.clear(); scanning=null; pending=null;request=null;
        model="FF180003";serial="TEST-XT3-111"; scans=0;joins=0;
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.NEARBY_WIFI_DEVICES,Manifest.permission.ACCESS_WIFI_STATE,Manifest.permission.CHANGE_WIFI_STATE);
        Shadows.shadowOf(app.getPackageManager()).setSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE,true);
        Shadows.shadowOf(app.getPackageManager()).setSystemFeature(PackageManager.FEATURE_WIFI,true);
        Shadows.shadowOf(app.getSystemService(LocationManager.class)).setLocationEnabled(true);
        app.getSystemService(WifiManager.class).setWifiEnabled(true);
        adapter=app.getSystemService(BluetoothManager.class).getAdapter();
        Shadows.shadowOf(adapter).setState(BluetoothAdapter.STATE_ON);
        assertNotNull(adapter.getBluetoothLeScanner());
    }
    static ScanResult advertised(int type){
        byte[] label=NAME.getBytes(StandardCharsets.UTF_8);
        ByteBuffer raw=ByteBuffer.allocate(2+label.length+18+9).order(ByteOrder.LITTLE_ENDIAN);
        raw.put((byte)(label.length+1)).put((byte)9).put(label);
        raw.put((byte)17).put((byte)7).putLong(XAPP.getLeastSignificantBits()).putLong(XAPP.getMostSignificantBits());
        raw.put((byte)8).put((byte)0xff).putShort((short)0x04d8).put((byte)type).put(SAMPLE);
        return new ScanResult(adapter.getRemoteDevice(BLE),ScanRecord.parseFromBytes(raw.array()),-43,System.nanoTime());
    }
    static void advance(long ms){
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }
    static String text(View root){
        if (root.getVisibility()!=View.VISIBLE)return "";
        if (root instanceof TextView) return ((TextView)root).getText().toString()+" | ";
        StringBuilder out=new StringBuilder();
        if (root instanceof ViewGroup){
            ViewGroup group=(ViewGroup)root;
            for(int i=0;i<group.getChildCount();i++)out.append(text(group.getChildAt(i)));
        }
        return out.toString();
    }
    static View find(View root,String label){
        if(root.getVisibility()!=View.VISIBLE)return null;
        if(root instanceof TextView && ((TextView)root).getText().toString().equals(label))return root;
        if(root instanceof ViewGroup){
            ViewGroup group=(ViewGroup)root;
            for(int i=0;i<group.getChildCount();i++){
                View target=find(group.getChildAt(i),label);if(target!=null)return target;
            }
        }
        return null;
    }
    static void press(View root,String label){
        View target=find(root,label);
        assertNotNull(label+" missing in "+text(root),target);
        while(!target.hasOnClickListeners() && target.getParent() instanceof View)target=(View)target.getParent();
        assertTrue(label+" disabled",target.isEnabled());
        assertTrue(label+" not clickable",target.performClick());
        ShadowLooper.idleMainLooper();
    }
    static AlertDialog dialog(){
        Dialog d=ShadowDialog.getLatestDialog();
        assertNotNull(d);
        assertTrue(d.isShowing());
        return (AlertDialog)d;
    }
    static void await(View root,BooleanSupplier condition)throws Exception {
        // The pair store runs off the UI thread. Wait bounded real time for its callbacks.
        for(int i=0;i<100;i++){
            advance(25);
            if(condition.getAsBoolean())return;
            Thread.sleep(10);
        }
        fail("timeout: "+text(root));
    }
    static View home(ActivityController<MainActivity> activity){
        ShadowLooper.idleMainLooper();
        return activity.get().getWindow().getDecorView();
    }
    static void choose(View root){
        assertNull(scanning);
        press(root,"首次配对");
        press(dialog().getWindow().getDecorView(),"开始查找");
        assertNotNull(text(root),scanning);
        ListView picker=dialog().getListView();
        scanning.onScanResult(1,advertised(1));
        ShadowLooper.idleMainLooper();
        assertEquals(0,picker.getCount());
        scanning.onBatchScanResults(Arrays.asList(advertised(2),advertised(2)));
        ShadowLooper.idleMainLooper();
        assertEquals("same camera must be deduplicated",1,picker.getCount());
        assertTrue(picker.getItemAtPosition(0).toString().contains(NAME));
        assertTrue(picker.performItemClick(picker.getAdapter().getView(0,null,picker),0,0));
        ShadowLooper.idleMainLooper();
        assertNull(scanning);
    }
    void reachJoin(View root,int count)throws Exception {
        await(root,() -> sessions.size()==count && sessions.get(count-1).launched);
        Link s=sessions.get(count-1);
        assertEquals(Arrays.asList("discover","00002a24","00002a25","aba356eb","85b9163e",
                "bf6dc9cf","49a12959","CCCD","600655e6"),s.trace);
        s.status(0x8002);
        assertNull("premature join",pending);
        s.status(count==1 ? 0x8001 : 1);
        await(root,() -> pending!=null && store.paired());
        assertEquals(new WifiNetworkSpecifier.Builder().setSsid(SSID).setBssid(MacAddress.fromString(AP)).build(),
                     request.getNetworkSpecifier());
        assertTrue(text(root),text(root).contains(SSID));
        s.status(1);assertEquals("duplicate join",count,joins);
        System.out.println("session "+count+" • scans="+scans+" • requests="+joins+" • "+s.trace);
    }
    void cancel(View root){
        press(root,"取消连接");
        assertNull(pending);
        assertTrue(sessions.get(sessions.size()-1).closed);
        assertTrue(text(root),text(root).contains("连接已配对相机"));
        assertTrue(text(root),text(root).contains("配对管理"));
    }
    static void manage(View root,String label){
        press(root,"配对管理");
        ListView list=dialog().getListView();
        for(int i=0;i<list.getCount();i++){
            if(!label.equals(list.getItemAtPosition(i).toString()))continue;
            assertTrue(list.performItemClick(list.getAdapter().getView(i,null,list),i,i));
            ShadowLooper.idleMainLooper();return;
        }
        fail("management item missing: "+label);
    }
    @Test public void disableAutoAndLaterForgetFromUi()throws Exception {
        try(ActivityController<MainActivity> first=Robolectric.buildActivity(MainActivity.class).setup()){
            View root=home(first);
            choose(root);
            reachJoin(root,1);
            cancel(root);
            manage(root,"关闭自动连接");
            assertFalse(store.automatic());
        }
        try(ActivityController<MainActivity> second=Robolectric.buildActivity(MainActivity.class).setup()){
            View root=home(second);
            advance(1500);
            assertEquals(1,sessions.size());
            assertNotNull(find(root,"连接已配对相机"));
            press(root,"连接已配对相机");
            reachJoin(root,2);
            cancel(root);
            manage(root,"忘记此相机");
            press(dialog().getWindow().getDecorView(),"忘记");
            assertFalse(store.paired());
            assertNotNull(find(root,"首次配对"));
        }
        try(ActivityController<MainActivity> third=Robolectric.buildActivity(MainActivity.class).setup()){
            View root=home(third);
            advance(1500);
            assertNotNull(find(root,"首次配对"));
            assertEquals(2,sessions.size());
            assertEquals(1,scans);assertEquals(2,joins);
        }
    }
    @Test public void revokedNearbyPermissionStopsAutoBeforeGatt()throws Exception{
        try(ActivityController<MainActivity> first=Robolectric.buildActivity(MainActivity.class).setup()){
            View root=home(first);
            choose(root);
            reachJoin(root,1);
        }
        assertNull(pending);
        assertTrue(sessions.get(0).closed);
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.NEARBY_WIFI_DEVICES);
        try(ActivityController<MainActivity> second=Robolectric.buildActivity(MainActivity.class).setup()){
            View root=home(second);
            advance(1500);
            assertTrue(text(root),text(root).contains("允许附近设备权限"));
            assertNotNull(find(root,"连接已配对相机"));
            assertTrue(store.paired());
            assertEquals(1,sessions.size());assertEquals(1,scans);assertEquals(1,joins);
            assertNull(pending);
        }
    }
    @Test public void differentSerialCannotReceiveRegistrationOnReopen()throws Exception{
        try(ActivityController<MainActivity> first=Robolectric.buildActivity(MainActivity.class).setup()){
            View root=home(first);
            choose(root);
            reachJoin(root,1);
            cancel(root);
        }
        serial="TEST-XT3-222";
        try(ActivityController<MainActivity> second=Robolectric.buildActivity(MainActivity.class).setup()){
            View root=home(second);
            await(root,() -> text(root).contains("机身与配对记录不一致"));
            assertEquals(Arrays.asList("discover","00002a24","00002a25"),sessions.get(1).trace);
            assertTrue(sessions.get(1).closed);
            assertTrue(store.paired());
            assertEquals(1,scans);assertEquals(1,joins);
            assertNull(pending);
        }
    }
    @Test public void pairAndReopenWithoutScanning()throws Exception{
        assertFalse(store.paired());
        try(ActivityController<MainActivity> first=Robolectric.buildActivity(MainActivity.class).setup()){
            View root=home(first);
            choose(root);
            reachJoin(root,1);
            assertTrue(store.automatic());
            cancel(root);
        }
        assertNotNull(new PairingStore(app).load());
        try(ActivityController<MainActivity> second=Robolectric.buildActivity(MainActivity.class).setup()){
            View root=home(second);
            reachJoin(root,2);
            assertNull(scanning);
            assertEquals("must reuse the remembered camera",1,scans);
            cancel(root);
        }
    }
    @Test public void returnToForegroundAndImportOriginal()throws Exception{
        ExecutorService peer=Executors.newSingleThreadExecutor();
        try(ActivityController<MainActivity> ui=Robolectric.buildActivity(MainActivity.class).setup()){
            View root=home(ui);
            choose(root);
            reachJoin(root,1);
            cancel(root);
            ui.pause().stop();advance(10000);
            assertEquals(1,sessions.size());
            ui.restart().start().resume().visible();
            reachJoin(root,2);
            assertEquals(1,scans);
            WifiSmoke.FILE=WifiSmoke.jpeg(2048,1200);
            WifiSmoke.PREVIEW=WifiSmoke.jpeg(160,96);
            try(WifiSmoke.Channels sockets=new WifiSmoke.Channels()){
                loopback=sockets;
                WifiSmoke.Destination album=Robolectric.setupContentProvider(WifiSmoke.Destination.class,"media");
                java.io.ByteArrayOutputStream received=new java.io.ByteArrayOutputStream();
                Shadows.shadowOf(ui.get().getContentResolver()).registerOutputStream(
                    Uri.parse("content://media/external_primary/images/media/1"),received);
                Future<Void> server=peer.submit(()->{
                    try(java.net.Socket s=sockets.listen.accept()){
                        assertTrue(s.getInetAddress().isLoopbackAddress());
                        WifiSmoke.serve(s,sockets,WifiSmoke.Scenario.BLE,new CountDownLatch(1));
                    }
                    return null;
                });
                Network cameraWifi=new Network(946);
                pending.onAvailable(cameraWifi);
                advance(400);
                assertTrue(sockets.attempts.isEmpty());
                LinkProperties lp=new LinkProperties();
                lp.addLinkAddress(new LinkAddress("192.168.0.21/24"));
                pending.onLinkPropertiesChanged(cameraWifi,lp);
                WifiSmoke.await(root,"DSCF2739.JPG",server);
                assertEquals(Collections.singletonList(55740),sockets.attempts);
                GridView grid=XtSmoke.grid(root);
                assertNotNull(((ImageView)((ViewGroup)grid.getChildAt(0)).getChildAt(0)).getDrawable());
                grid.performItemClick(grid.getChildAt(0),0,grid.getItemIdAtPosition(0));
                XtSmoke.settle(60);press(root,"保存 1 张到相册");
                WifiSmoke.await(root,"已存 1 张",server);
                assertArrayEquals(WifiSmoke.FILE,received.toByteArray());assertEquals(1,album.published.size());
                press(root,"断开");server.get(3,TimeUnit.SECONDS);
                assertNull(pending);
                String log=ui.get().getSharedPreferences("diagnostics_v1",Context.MODE_PRIVATE).getString("rows","");
                for(String tag:new String[]{"AUTO","AP_READY","WIFI_JOIN","IP_WAIT","CONNECTED","XAPP","ALBUM","SAVE_OK"})
                    assertTrue("missing event "+tag,log.contains(" "+tag+"\n"));
                for(String identifier:new String[]{NAME,SSID,serial,AP,BLE,"DSCF2739","192.168.","Pictures/"})
                    assertFalse("diagnostic privacy",log.contains(identifier));
                System.out.println("PASS paired foreground reconnect, XApp gallery, JPEG "+received.size()+" bytes unmodified");
            }
        }finally{loopback=null;peer.shutdownNow();}
    }
    @Test public void similarModelIsRejectedBeforeRegistration(){
        model="FUJIFILM X-T30";
        try(ActivityController<MainActivity> first=Robolectric.buildActivity(MainActivity.class).setup()){
            View root=home(first);
            choose(root);
            advance(2000);
            assertTrue(text(root),text(root).contains("未被识别为 X-T3"));
            assertEquals(Arrays.asList("discover","00002a24"),sessions.get(0).trace);
            assertTrue(sessions.get(0).closed);
            assertFalse(store.paired());assertEquals(0,joins);
        }
    }
    @Test public void cancellationWhileWaitingIgnoresLateReady()throws Exception{
        try(ActivityController<MainActivity> first=Robolectric.buildActivity(MainActivity.class).setup()){
            View root=home(first);
            choose(root);
            await(root,() -> !sessions.isEmpty() && sessions.get(0).launched && store.paired());
            cancel(root);
            sessions.get(0).status(1);advance(51000);
            assertEquals(0,joins);assertNull(scanning);assertNull(pending);
            assertTrue(text(root),text(root).contains("连接已配对相机"));
        }
    }
}

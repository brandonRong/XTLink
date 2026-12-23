package cn.xtlink.camera;

import android.Manifest;
import static cn.xtlink.camera.Diagnostics.Event.*;
import android.app.AlertDialog;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.*;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.widget.ArrayAdapter;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A foreground-only attempt. The temporary network is held for the entire gallery session. */
final class AutoLink implements BluetoothLink.Listener,CameraNetwork.Listener {
    static final int PERMISSION=41;
    private final MainActivity a;
    private final PairingStore store;
    private final boolean initial;
    private final List<CameraPair> choices=new ArrayList<>();
    private final ExecutorService storage=Executors.newSingleThreadExecutor();
    private BluetoothLink bluetooth;
    private CameraNetwork wifi;
    private AlertDialog picker;
    private ArrayAdapter<String> labels;
    private boolean closed,xapp,connected;
    String source;
    AutoLink(MainActivity a,PairingStore store,boolean initial){this.a=a;this.store=store;this.initial=initial;}

    static String[] permissions(){
        List<String> p=new ArrayList<>();
        if(Build.VERSION.SDK_INT>=31){
            p.add(Manifest.permission.BLUETOOTH_SCAN);p.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if(Build.VERSION.SDK_INT>=33)p.add(Manifest.permission.NEARBY_WIFI_DEVICES);
        else{p.add(Manifest.permission.ACCESS_COARSE_LOCATION);p.add(Manifest.permission.ACCESS_FINE_LOCATION);}
        return p.toArray(new String[0]);
    }
    private boolean allowed(){
        for(String p:permissions())if(a.checkSelfPermission(p)!=PackageManager.PERMISSION_GRANTED)return false;
        return true;
    }
    void start(boolean automatic){
        if(!allowed()){
            if(!automatic){a.diag.mark(Diagnostics.Event.PERMISSION);a.requestPermissions(permissions(),PERMISSION);return;}
            a.diag.mark(DENIED);
            failed("请点「连接已配对相机」并允许附近设备权限。");return;
        }
        proceed();
    }
    void proceed(){
        if(closed || bluetooth!=null)return;
        if(!allowed()){
            a.diag.mark(DENIED);
            failed(Build.VERSION.SDK_INT>=33?"请允许附近设备权限，或使用手动 Wi-Fi。":
                    "此安卓版本的无线配对需要精确位置权限，也可使用手动 Wi-Fi。");return;
        }
        try{
            BluetoothManager manager=a.getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter=manager==null?null:manager.getAdapter();
            if(adapter==null || !adapter.isEnabled()){a.diag.mark(BT_OFF);failed("请打开手机蓝牙后重试。");return;}
            WifiManager wm=a.getApplicationContext().getSystemService(WifiManager.class);
            if(wm==null || !wm.isWifiEnabled()){a.diag.mark(WIFI_OFF);failed("请打开手机 Wi-Fi 后重试，无需手动选择网络。");return;}
            if(Build.VERSION.SDK_INT<33){
                LocationManager loc=a.getSystemService(LocationManager.class);
                if(loc!=null && !loc.isLocationEnabled()){a.diag.mark(LOCATION_OFF);failed("此安卓版本需要先在系统中开启定位才能自动连接。");return;}
            }
            bluetooth=new BluetoothLink(a,adapter,this);
            if(initial)choose();
            else{
                status("正在读取本机配对记录…");
                storage.execute(()->{
                    try{
                        CameraPair p=store.load();
                        a.handler.post(()->{if(!closed){source=Photo.digest("paired:"+p.serial);bluetooth.connect(p);}});
                    }catch(Exception unavailable){
                        a.diag.problem(PAIR_LOAD_FAIL,unavailable);
                        a.handler.post(()->failed("无法读取本机配对记录，请在「配对管理」中重新配对。"));
                    }
                });
            }
        }catch(SecurityException blocked){a.diag.problem(DENIED,blocked);failed("系统未允许使用蓝牙或附近设备。");}
    }
    private void choose(){
        labels=new ArrayAdapter<>(a,android.R.layout.simple_list_item_1);
        picker=new AlertDialog.Builder(a).setTitle("正在查找配对中的 X-T3…")
            .setAdapter(labels,(d,i)->{if(i>=0 && i<choices.size())bluetooth.connect(choices.get(i));})
            .setOnCancelListener(d->failed("已取消配对"))
            .setNegativeButton("取消",(d,i)->failed("已取消配对")).show();
        status("请保持机身在「配对注册」画面。");
        a.diag.mark(SCAN);bluetooth.scan();
    }
    @Override public void found(CameraPair camera){
        if(closed || picker==null || !picker.isShowing())return;
        for(int i=0;i<choices.size();i++){
            CameraPair old=choices.get(i);
            if(old.address.equals(camera.address)){
                if(camera.xapp || !old.xapp)choices.set(i,camera);
                return;
            }
        }
        if(choices.isEmpty())a.diag.mark(FOUND);
        choices.add(camera);
        String suffix=camera.address.length()>=5?camera.address.substring(camera.address.length()-5):"";
        labels.add(camera.name+"    ·    "+suffix);
        picker.setTitle("选择自己的 X-T3");
    }
    @Override public void status(String text){if(!closed)a.note(text,false);}
    @Override public void registered(CameraPair pair){
        if(closed)return;
        source=Photo.digest("paired:"+pair.serial);
        storage.execute(()->{
            try{store.save(pair);a.diag.mark(PAIRED);}
            catch(Exception e){
                a.diag.problem(PAIR_SAVE_FAIL,e);
                a.handler.post(()->{if(!closed)a.toast("无法保存本机配对记录，下次可能需重新配对。");});
            }
        });
    }
    @Override public void ready(String ssid,String bssid,boolean xapp){
        if(closed || wifi!=null)return;
        this.xapp=xapp;
        status("相机热点已开启。正在加入 "+ssid+"，如系统询问请选择连接。");
        a.diag.mark(AP_READY);
        wifi=new CameraNetwork(a,this);
        a.diag.mark(WIFI_JOIN);
        wifi.request(ssid,bssid);
    }
    @Override public void ready(Network network){
        if(closed || connected)return;
        connected=true;
        a.beginAuto(this,network,xapp);
    }
    @Override public void failed(String reason){
        if(!closed)a.end(reason,true);
    }
    void close(){
        closed=true;
        if(picker!=null)picker.dismiss();
        if(wifi!=null)wifi.close();
        if(bluetooth!=null)bluetooth.close();
        storage.shutdown();
    }
}

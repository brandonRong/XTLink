package cn.xtlink.camera;

import android.annotation.SuppressLint;
import static cn.xtlink.camera.Diagnostics.Event.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Context;
import android.os.*;
import java.util.*;

@SuppressLint("MissingPermission")
final class BluetoothLink implements BleProtocol.Port {
    interface Listener {
        void found(CameraPair camera);
        void status(String text);
        void registered(CameraPair pair);
        void ready(String ssid,String bssid,boolean modern);
        void failed(String reason);
    }
    private final Context context;
    private final BluetoothAdapter adapter;
    private final Listener listener;
    private final Handler main=new Handler(Looper.getMainLooper());
    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BleProtocol protocol;
    private boolean closed,launched,discovered;
    private final Diagnostics diag;
    private final Runnable timeout=this::timedOut;
    private void timedOut(){
        diag.mark(BLE_TIMEOUT);
        error("相机没有响应。请开启机身，半按快门，确认蓝牙已打开并退出其他相机应用。");
    }
    BluetoothLink(Context context,BluetoothAdapter adapter,Listener listener){
        this.context=context;this.adapter=adapter;this.listener=listener;
        diag=XTLink.log(context);
    }
    private void safely(Runnable action){
        if(closed)return;
        try{action.run();}
        catch(SecurityException e){error("请在系统设置中允许映渡访问附近设备。");}
        catch(IllegalArgumentException|IllegalStateException e){error("蓝牙连接不可用，请检查蓝牙和配对记录。");}
    }
    void scan(){
        safely(()->{
            scanner=adapter.getBluetoothLeScanner();
            if(scanner==null){error("请先开启手机蓝牙。");return;}
            ScanFilter fuji=new ScanFilter.Builder().setManufacturerData(0x04d8,new byte[]{2}).build();
            ScanSettings mode=new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
            scanner.startScan(Collections.singletonList(fuji),mode,scan);
            main.postDelayed(()->{if(scanner!=null)error("未选中相机。请在 X-T3 的「配对注册」画面重新查找。");},45000);
        });
    }
    private final ScanCallback scan=new ScanCallback(){
        @Override public void onScanFailed(int code){
            main.post(()->{if(!closed && scanner!=null){
                diag.code(SCAN_FAIL,code);error("蓝牙搜索未能启动（"+code+"），请稍后重试。");
            }});
        }
        @Override public void onScanResult(int type,ScanResult result){main.post(()->safely(()->accept(result)));}
        @Override public void onBatchScanResults(List<ScanResult> results){for(ScanResult r:results)onScanResult(0,r);}
    };
    private void accept(ScanResult result){
        if(scanner==null || result==null)return;
        ScanRecord record=result.getScanRecord();
        if(record==null)return;
        List<ParcelUuid> ids=record.getServiceUuids();
        if(ids==null)return;
        CameraPair pair=CameraPair.candidate(result.getDevice().getAddress(),record.getDeviceName(),
            record.getManufacturerSpecificData(0x04d8),ids.contains(new ParcelUuid(BleProtocol.XAPP)),
            ids.contains(new ParcelUuid(BleProtocol.CLASSIC)),ids.contains(new ParcelUuid(BleProtocol.STANDBY)));
        if(pair!=null)listener.found(pair);
    }
    private void stopScan(){
        BluetoothLeScanner s=scanner;scanner=null;
        if(s!=null)try{s.stopScan(scan);}catch(IllegalStateException|SecurityException ignored){}
    }
    void connect(CameraPair camera){
        if(closed || protocol!=null)return;
        stopScan();
        safely(()->{
            status(camera.serial.isEmpty()?"正在连接所选相机…":"正在用蓝牙连接已配对的 X-T3…");
            diag.mark(BLE_CONNECT);
            protocol=new BleProtocol(camera,this);
            main.postDelayed(timeout,camera.serial.isEmpty()?45000:18000);
            BluetoothDevice device=adapter.getRemoteDevice(camera.address);
            gatt=device.connectGatt(context,false,callbacks,BluetoothDevice.TRANSPORT_LE);
            if(gatt==null)error("蓝牙连接请求未能启动。");
        });
    }
    private void receive(BluetoothGatt source,Runnable action){
        main.post(()->{if(gatt==source && !launched)safely(action);});
    }
    private final BluetoothGattCallback callbacks=new BluetoothGattCallback(){
        @Override public void onConnectionStateChange(BluetoothGatt g,int status,int state){
            receive(g,()->{
                diag.code(GATT,status);
                if(status!=BluetoothGatt.GATT_SUCCESS || state==BluetoothProfile.STATE_DISCONNECTED){
                    error("未连上 X-T3（蓝牙 "+status+"）。请半按快门，确认配对目标为 XT Link。");
                }else if(state==BluetoothProfile.STATE_CONNECTED && !discovered){
                    discovered=true;
                    if(!g.discoverServices())error("无法查询相机蓝牙服务。");
                }
            });
        }
        @Override public void onServicesDiscovered(BluetoothGatt g,int code){
            receive(g,()->{
                diag.code(SERVICES,code);
                if(code!=0 || g.getService(BleProtocol.PAIR)==null){
                    error("未发现 X-T3 配对服务，仍可使用手动 Wi-Fi。");return;
                }
                protocol.start();
            });
        }
        @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value,int code){
            byte[] copy=value==null?null:value.clone();
            receive(g,()->{
                if(code!=0)diag.code(GATT_READ_FAIL,code);
                protocol.read(c.getUuid(),copy,code==BluetoothGatt.GATT_SUCCESS);
            });
        }
        @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,int code){
            onCharacteristicRead(g,c,c.getValue(),code);
        }
        @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int code){
            receive(g,()->{
                if(code!=0)diag.code(GATT_WRITE_FAIL,code);
                protocol.written(c.getUuid(),code==BluetoothGatt.GATT_SUCCESS);
            });
        }
        @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int code){
            if(d.getUuid().equals(BleProtocol.CCC) && d.getCharacteristic().getUuid().equals(BleProtocol.AP))
                receive(g,()->protocol.subscribed());
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value){
            byte[] copy=value==null?null:value.clone();
            receive(g,()->protocol.changed(c.getUuid(),copy));
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){
            onCharacteristicChanged(g,c,c.getValue());
        }
    };
    private BluetoothGattCharacteristic find(UUID service,UUID id){
        BluetoothGattService s=gatt.getService(service);return s==null?null:s.getCharacteristic(id);
    }
    @Override public boolean read(UUID service,UUID id){
        if(id.equals(BleProtocol.MODEL))diag.mark(CHECK_MODEL);
        else if(id.equals(BleProtocol.SERIAL))diag.mark(CHECK_BODY);
        else if(id.equals(BleProtocol.SSID))diag.mark(WIFI_INFO);
        BluetoothGattCharacteristic c=find(service,id);
        return c!=null && gatt.readCharacteristic(c);
    }
    @Override public boolean write(UUID service,UUID id,byte[] data){
        if(id.equals(BleProtocol.REGISTER))diag.mark(REGISTER);
        else if(id.equals(BleProtocol.CLIENT))diag.mark(CLIENT);
        else if(id.equals(BleProtocol.LAUNCH))diag.mark(START_AP);
        BluetoothGattCharacteristic c=find(service,id);
        if(c==null)return false;
        if(Build.VERSION.SDK_INT>=33)
            return gatt.writeCharacteristic(c,data,BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)==BluetoothStatusCodes.SUCCESS;
        c.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        return c.setValue(data) && gatt.writeCharacteristic(c);
    }
    @Override public boolean subscribe(UUID service,UUID id){
        BluetoothGattCharacteristic c=find(service,id);
        if(c==null || !gatt.setCharacteristicNotification(c,true))return false;
        BluetoothGattDescriptor d=c.getDescriptor(BleProtocol.CCC);
        if(d==null)return false;
        byte[] value=(c.getProperties()&BluetoothGattCharacteristic.PROPERTY_INDICATE)!=0
                ?BluetoothGattDescriptor.ENABLE_INDICATION_VALUE:BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE;
        if(Build.VERSION.SDK_INT>=33)return gatt.writeDescriptor(d,value)==BluetoothStatusCodes.SUCCESS;
        return d.setValue(value) && gatt.writeDescriptor(d);
    }
    @Override public void later(int ms,Runnable task){main.postDelayed(()->safely(task),ms);}
    @Override public void status(String text){listener.status(text);}
    @Override public void registered(CameraPair pair){listener.registered(pair);}
    @Override public void error(String reason){if(!closed){diag.mark(BLE_FAIL);close();listener.failed(reason);}}
    @Override public void ready(String ssid,String bssid,boolean modern){
        launched=true;main.removeCallbacks(timeout);listener.ready(ssid,bssid,modern);
    }
    void close(){
        closed=true;main.removeCallbacksAndMessages(null);stopScan();
        BluetoothGatt current=gatt;gatt=null;
        if(current!=null){
            try{current.disconnect();}catch(SecurityException ignored){}
            try{current.close();}catch(SecurityException ignored){}
        }
    }
}

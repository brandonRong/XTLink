package cn.xtlink.camera;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import java.io.*;
import java.net.*;

/** No free-form logging API. Only fixed event names, relative time and numeric codes leave the caller. */
final class Diagnostics {
    enum Event {
        OPEN, PAIR, AUTO, RECONNECT, MANUAL_WIFI, USB, CARD,
        PERMISSION, DENIED, BT_OFF, WIFI_OFF, LOCATION_OFF, PAIR_LOAD_FAIL, PAIR_SAVE_FAIL,
        SCAN, SCAN_FAIL, FOUND, BLE_CONNECT, GATT, SERVICES, GATT_READ_FAIL, GATT_WRITE_FAIL,
        BLE_TIMEOUT, BLE_FAIL, CHECK_MODEL, CHECK_BODY, REGISTER, CLIENT, WIFI_INFO,
        PAIRED, START_AP, AP_READY, WIFI_JOIN, IP_WAIT, IP_TIMEOUT, WIFI_INVALID, WIFI_TIMEOUT,
        WIFI_UNAVAILABLE, WIFI_LOST, WIFI_SWITCHED, WIFI_FAIL, CONNECTED, XAPP, CLASSIC,
        SOCKET, RETRY, OPEN_CAMERA, LIST, EMPTY, ALBUM, CAMERA_FAIL, KEEPALIVE_FAIL,
        THUMB_FAIL, SAVE, SAVE_OK, SAVE_STOP, SAVE_FAIL, USB_MISSING, USB_FAIL,
        CATALOG, CATALOG_STOP, CATALOG_FAIL, CACHE_HIT, RESUME, HISTORY_FAIL,
        PREVIEW, PREVIEW_FAIL, SMALL_IMAGE, PARK, RETURN,
        FIRST_TILE, INDEX_HIT, INDEX_FAIL, SYNC_ON, SYNC_OFF, SYNC_FAIL, SYNC_SAVED,
        RATING, RATING_FAIL, SLOT, SLOT_FAIL, REFRESH, EDIT, EDIT_OK, EDIT_FAIL,
        LIVE, LIVE_FRAME, LIVE_FAIL, LIVE_END, AF, STEP, SHUTTER, REMOTE_FAIL,
        CANCEL, IDLE_CLOSE, DISCONNECT, CRASH
    }
    private static final String ROWS="rows";
    private static final int LIMIT=32;
    private final SharedPreferences prefs;
    private long start=SystemClock.elapsedRealtime();
    private final java.util.LinkedHashMap<String,Long> stages=new java.util.LinkedHashMap<>();
    private void stage(Event e,long ms){
        String label;
        switch(e){
            case SCAN:label="开始扫描";break;
            case FOUND:label="发现相机";break;
            case GATT:label="蓝牙连接";break;
            case AP_READY:label="相机热点就绪";break;
            case WIFI_JOIN:label="申请加入 Wi-Fi";break;
            case CONNECTED:label="接入 Wi-Fi";break;
            case OPEN_CAMERA:label="开始相机握手";break;
            case LIST:label="握手完成";break;
            case ALBUM:label="目录就绪";break;
            case FIRST_TILE:label="首张缩略图";break;
            case CAMERA_FAIL:case WIFI_FAIL:case BLE_FAIL:case WIFI_TIMEOUT:case BLE_TIMEOUT:
            case IP_TIMEOUT:label="连接失败";break;
            default:return;
        }
        if(!stages.containsKey(label))stages.put(label,ms);
    }
    synchronized String timings(){
        if(!enabled())return "已暂停日志。开启记录并重新连接后可查看耗时。";
        if(stages.isEmpty())return "本次还没有连接记录。";
        StringBuilder b=new StringBuilder("最近一次连接，含等待机身或系统确认的时间。\n");
        long last=0;
        for(java.util.Map.Entry<String,Long> pair:stages.entrySet()){
            b.append("\n").append(pair.getKey()).append("    +").append(pair.getValue()-last).append(" ms");
            last=pair.getValue();
        }
        return b.append("\n\n合计    ").append(last).append(" ms").toString();
    }

    Diagnostics(Context context){
        prefs=context.getSharedPreferences("diagnostics_v1",Context.MODE_PRIVATE);
    }
    boolean enabled(){return prefs.getBoolean("enabled",true);}
    synchronized void enabled(boolean value){prefs.edit().putBoolean("enabled",value).apply();}
    synchronized void clear(){stages.clear();prefs.edit().remove(ROWS).apply();}
    synchronized void begin(Event event){
        start=SystemClock.elapsedRealtime();stages.clear();
        mark(event);
    }
    void mark(Event event){append(event,"",false);}
    void code(Event event,int status){append(event," "+status,false);}

    void problem(Event event,Throwable error){
        if(!enabled())return;
        String reason;
        if(error instanceof FujiWifi.Refused)reason=((FujiWifi.Refused)error).label;
        else if(error instanceof FujiWifi.LinkFailure)reason=((FujiWifi.LinkFailure)error).label;
        else if(error instanceof SocketTimeoutException)reason="TIMEOUT";
        else if(error instanceof NoRouteToHostException)reason="NO_ROUTE";
        else if(error instanceof ConnectException)reason="CONNECT";
        else if(error instanceof SocketException)reason="SOCKET";
        else if(error instanceof EOFException)reason="EOF";
        else if(error instanceof FileNotFoundException)reason="FILE";
        else if(error instanceof SecurityException)reason="PERMISSION";
        else if(error instanceof InterruptedIOException || error instanceof InterruptedException)reason="STOP";
        else if(error instanceof IOException)reason="IO";
        else if(error instanceof IllegalStateException)reason="STATE";
        else if(error instanceof IllegalArgumentException)reason="ARG";
        else if(error instanceof NullPointerException)reason="NULL";
        else if(error instanceof OutOfMemoryError)reason="MEMORY";
        else reason="OTHER";
        // Never include exception messages, raw stack text, system paths or device-supplied strings.
        for(StackTraceElement frame:error.getStackTrace()){
            if(!frame.getClassName().startsWith("cn.xtlink.camera.") || frame.getLineNumber()<=0)continue;
            String source=frame.getFileName();
            if(source!=null && source.matches("(MainActivity|AutoLink|BleProtocol|BluetoothLink|CameraNetwork|FujiWifi|Gallery|Album|UsbCamera|CardFolder|CheckedPhoto|FeedbackActivity|PairingStore|Ui|CameraArt|Glyph|ImportStore|ThumbnailCache|Photo|PhotoPreview|PhotoCatalog|Transfer|CheckedMovie|FujiRating|LiveView|RemotePanel|Watch|StudioActivity|StudioEngine|CubeLut|DirectoryCache)\\.java")){
                reason+=" "+source.substring(0,source.length()-5)+"#"+frame.getLineNumber();
                break;
            }
        }
        append(event," "+reason,event==Event.CRASH);
    }
    private synchronized void append(Event event,String detail,boolean sync){
        if(!enabled())return;
        String rows=prefs.getString(ROWS,"");
        long elapsed=Math.max(0,SystemClock.elapsedRealtime()-start);
        stage(event,elapsed);
        rows+=elapsed+" "+event.name()+detail+"\n";
        int count=0;
        for(int i=rows.length()-1;i>=0;i--){
            if(rows.charAt(i)=='\n' && ++count>LIMIT){rows=rows.substring(i+1);break;}
        }
        SharedPreferences.Editor edit=prefs.edit().putString(ROWS,rows);
        if(sync)edit.commit();else edit.apply();
    }
    String rows(){return prefs.getString(ROWS,"");}
    String header(){return "XTLink "+XTLink.VERSION+" / X-T3 / API "+Build.VERSION.SDK_INT+" / ms";}
}

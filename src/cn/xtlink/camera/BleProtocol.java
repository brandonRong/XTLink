package cn.xtlink.camera;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

/** X-T3 Basic registration and gallery wake. At most one outstanding ATT operation. */
final class BleProtocol {
    static final UUID INFO=uuid("0000180a-0000-1000-8000-00805f9b34fb"),
            MODEL=uuid("00002a24-0000-1000-8000-00805f9b34fb"),
            SERIAL=uuid("00002a25-0000-1000-8000-00805f9b34fb"),
            CLASSIC=uuid("117c4142-edd4-4c77-8696-dd18eebb770a"),
            XAPP=uuid("af854c2e-b214-458e-97e2-912c4ecf2cb8"),
            STANDBY=uuid("731893f9-744e-4899-b7e3-174106ff2b82"),
            PAIR=uuid("91f1de68-dff6-466e-8b65-ff13b0f16fb8"),
            REGISTER=uuid("aba356eb-9633-4e60-b73f-f52516dbd671"),
            CLIENT=uuid("85b9163e-62d1-49ff-a6f5-054b4630d4a1"),
            NETWORK=uuid("4e941240-d01d-46b9-a5ea-67636806830b"),
            SSID=uuid("bf6dc9cf-3606-4ec9-a4c8-d77576e93ea4"),
            BSSID=uuid("49a12959-dfaa-4eb2-89ce-62548ad948f3"),
            STATE=uuid("4c0020fe-f3b6-40de-acc9-77d129067b14"),
            AP=uuid("a68e3f66-0fcc-4395-8d4c-aa980b5877fa"),
            CONTROL=uuid("6514eb81-4e8f-458d-aa2a-e691336cdfac"),
            LAUNCH=uuid("600655e6-3637-42f1-8fb2-44efc5c63b13"),
            CCC=uuid("00002902-0000-1000-8000-00805f9b34fb");
    private static UUID uuid(String id){return UUID.fromString(id);}
    interface Port {
        boolean read(UUID service,UUID characteristic);
        boolean write(UUID service,UUID characteristic,byte[] value);
        boolean subscribe(UUID service,UUID characteristic);
        void later(int ms,Runnable fn);
        void status(String detail);
        void registered(CameraPair pair);
        void ready(String ssid,String bssid,boolean xapp);
        void error(String reason);
    }
    private enum Stage { NEW, MODEL, SERIAL, REGISTRATION, CLIENT, SSID, MAC, SUBSCRIBE, DELAY, START, WATCH, POLL, DONE }
    private Stage stage=Stage.NEW;
    private final Port port;
    private final CameraPair original;
    private String ssid,bssid,serial;
    private int starts,polls;
    private boolean up;
    BleProtocol(CameraPair original,Port port){this.original=original;this.port=port;}
    private void abort(String message){if(stage!=Stage.DONE){stage=Stage.DONE;port.error(message);}}
    void start(){
        if(stage!=Stage.NEW)return;
        stage=Stage.MODEL;
        if(!port.read(INFO,MODEL))abort("无法识别机型，请在 X-T3 上打开配对注册。");
    }
    private static String string(byte[] b){
        if(b==null)return "";
        int end=0;while(end<b.length && b[end]!=0)end++;
        return new String(b,0,end,StandardCharsets.UTF_8).trim();
    }
    void read(UUID id,byte[] bytes,boolean ok){
        String value=ok?string(bytes):"";
        if(stage==Stage.MODEL && id.equals(MODEL)){
            String model=value.toUpperCase(Locale.ROOT);
            if(!(model.equals("FF180003") || model.equals("X-T3") || model.equals("FUJIFILM X-T3"))){
                abort("这台设备未被识别为 X-T3，请核对相机型号。");return;
            }
            stage=Stage.SERIAL;
            if(!port.read(INFO,SERIAL))abort("相机未提供机身编号。");
        }else if(stage==Stage.SERIAL && id.equals(SERIAL)){
            if(value.isEmpty() || (!original.serial.isEmpty() && !original.serial.equals(value))){
                abort("机身与配对记录不一致。请确认所选相机，必要时重新配对。");return;
            }
            serial=value;
            stage=Stage.REGISTRATION;
            port.status(original.serial.isEmpty()?"正在配对，请在机身上确认 XT Link":"正在验证已配对的 X-T3");
            if(!port.write(PAIR,REGISTER,original.request()))abort("相机不支持当前配对方式。");
        }else if(stage==Stage.SSID && id.equals(SSID)){
            if(value.isEmpty() || value.indexOf('\ufffd')>=0 || value.getBytes(StandardCharsets.UTF_8).length>32){
                abort("未读到相机 Wi-Fi 名称，请确认配对完成。");return;
            }
            ssid=value;stage=Stage.MAC;
            if(original.serial.isEmpty())port.registered(original.identified(serial));
            if(!port.read(CLASSIC,BSSID))subscribe();
        }else if(stage==Stage.MAC && id.equals(BSSID)){
            String mac=value.toUpperCase(Locale.ROOT).replace('-',':');
            if(mac.matches("[0-9A-F][02468ACE](:[0-9A-F]{2}){5}") &&
                    !mac.equals("00:00:00:00:00:00") && !mac.equals("02:00:00:00:00:00"))bssid=mac;
            subscribe();
        }else if(stage==Stage.POLL && id.equals(AP)){
            // A ready indication can arrive while an older status read is still pending.
            if(!up && ok && bytes!=null && bytes.length!=0)observe(bytes);
            if(up){finish();return;}
            if(ok && bytes!=null && bytes.length>0 && bytes[0]==0 && starts<4)delay(350);
            else watch(550);
        }
    }
    void written(UUID id,boolean ok){
        if(stage==Stage.REGISTRATION && id.equals(REGISTER)){
            if(!ok){abort("机身未接受配对。请检查配对目标和 XT Link，或在「配对管理」重新配对。");return;}
            stage=Stage.CLIENT;
            if(!port.write(PAIR,CLIENT,"XT Link".getBytes(StandardCharsets.UTF_8)))abort("未能登记手机名称。");
        }else if(stage==Stage.CLIENT && id.equals(CLIENT)){
            if(!ok){abort("机身没有确认 XT Link，请重新配对。");return;}
            stage=Stage.SSID;
            if(!port.read(NETWORK,SSID))abort("无法读取相机 Wi-Fi，请用手动连接。");
        }else if(stage==Stage.START && id.equals(LAUNCH)){
            if(!ok){abort("相机拒绝开启 Wi-Fi，请拔掉 USB 并回到拍摄画面。");return;}
            if(up)finish();else watch(500);
        }
    }
    private void subscribe(){
        stage=Stage.SUBSCRIBE;
        if(!port.subscribe(STATE,AP))subscribed();
    }
    // Cameras that decline indications are polled over the same GATT connection.
    void subscribed(){
        if(stage==Stage.SUBSCRIBE){
            port.status("正在通过蓝牙开启相机 Wi-Fi…");
            delay(original.serial.isEmpty()?1000:450);
        }
    }
    private void delay(int ms){
        stage=Stage.DELAY;
        port.later(ms,()->{
            if(stage!=Stage.DELAY)return;
            if(up){finish();return;}
            stage=Stage.START;starts++;
            if(!port.write(CONTROL,LAUNCH,new byte[]{3,0}))abort("机身没有提供相册启动功能。");
        });
    }
    private void observe(byte[] value){
        if(value==null || value.length<1 || value.length>2)return;
        int v=(value[0]&255)+(value.length>1?(value[1]&255)<<8:0);
        up=v==1 || v==0x8001;
    }
    void changed(UUID id,byte[] value){
        if(!id.equals(AP) || starts==0 || stage==Stage.DONE)return;
        observe(value);
        if(up && (stage==Stage.WATCH || stage==Stage.DELAY))finish();
    }
    private void watch(int ms){
        if(++polls>22){abort("相机 Wi-Fi 尚未就绪。请退出菜单、拔掉 USB，再试一次。");return;}
        stage=Stage.WATCH;
        port.later(ms,()->{
            if(stage!=Stage.WATCH)return;
            stage=Stage.POLL;
            if(!port.read(STATE,AP))watch(600);
        });
    }
    private void finish(){
        if(stage==Stage.DONE)return;
        stage=Stage.DONE;
        port.ready(ssid,bssid,original.xapp);
    }
}

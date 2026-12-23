package cn.xtlink.camera;

import android.app.*;
import android.content.*;
import android.hardware.usb.*;
import android.net.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.List;
import java.util.concurrent.*;
import javax.net.SocketFactory;
import static cn.xtlink.camera.Diagnostics.Event.*;

public final class MainActivity extends Ui {
    static final String USB_ACTION="cn.xtlink.camera.USB_PERMISSION";
    static final int FOLDER=12, FEEDBACK=13, STUDIO=14;
    private int nextTool;
    Diagnostics diag;
    final Handler handler=new Handler(Looper.getMainLooper());
    private UsbManager usb;
    private ConnectivityManager connectivity;
    private UsbDevice pendingUsb;
    private TextView homeStatus,connectButton;
    private XTLink app;
    private boolean parked;
    private long parkedUntil;
    private boolean seeking, foreground, usbPermissionReceiver;
    private long waitUntil;
    private Session active;
    private Gallery gallery;
    private RemotePanel field;
    private PairingStore pairs;
    private AutoLink automatic;
    private boolean onOpen,choosingFolder;
    private final BroadcastReceiver permission=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            if(!USB_ACTION.equals(intent.getAction()) || pendingUsb==null)return;
            UsbDevice device=pendingUsb;pendingUsb=null;
            if(active!=null || automatic!=null || seeking)return;
            if(usb.hasPermission(device))startUsb(device);
            else {diag.mark(DENIED);note("未获得 USB 访问权限。重新连接时请选择允许。",true);}
        }
    };

    final class Session {
        final ExecutorService worker=Executors.newSingleThreadExecutor();
        final long started=SystemClock.elapsedRealtime();
        final String mode;
        final PhotoPreview preview=new PhotoPreview(MainActivity.this);
        String sourceKey;
        volatile Camera camera;
        volatile Socket connection;
        volatile boolean stopped;
        boolean transferring,offeredQueue;
        Session(String mode){this.mode=mode;}
        void ui(Runnable action){handler.post(()->{if(active==this && !stopped)action.run();});}
        void close(){
            stopped=true;
            worker.shutdownNow();
            preview.close();
            Camera src=camera;
            if(src!=null)src.close();
            else if(connection!=null)try{connection.close();}catch(IOException ignored){}
        }
        void fail(Diagnostics.Event event,Exception e){ui(()->{diag.problem(event,e);end(message(e),true);});}
        void showGallery(List<Photo> files,String notice){
            preview.discard(null);
            PhotoCatalog catalog=new PhotoCatalog(camera,sourceKey,files,app.imports);
            ui(()->{
                if(field!=null){field.dispose();field=null;}
                if(gallery!=null)gallery.dismiss();
                diag.mark(ALBUM);
                gallery=new Gallery(MainActivity.this,this,catalog,app.thumbs);
                gallery.show();
                int requested=nextTool;nextTool=0;
                if(!notice.isEmpty())gallery.notice(notice);
                else if(!camera.onCameraQueue() && requested!=0)gallery.fromHome(requested);
            });
        }
        void run(Camera source, Network network, boolean xapp){
            worker.execute(()->{
                try{
                    if(network!=null){
                        diag.mark(SOCKET);
                        SocketFactory factory=network.getSocketFactory();
                        // The phone can acquire its address slightly before the camera is listening.
                        for(int attempt=0;attempt<2;attempt++){
                            Socket socket=factory.createSocket();connection=socket;
                            if(stopped){socket.close();return;}
                            try{
                                socket.connect(new InetSocketAddress("192.168.0.1",55740),3000);
                                camera=new FujiWifi(socket,factory,xapp);
                                break;
                            }catch(ConnectException | NoRouteToHostException e){
                                socket.close();
                                if(attempt==1 || stopped)throw e;
                                diag.problem(RETRY,e);
                                Thread.sleep(350);
                            }
                        }
                    }else camera=source;
                    if(stopped){camera.close();return;}
                    diag.mark(OPEN_CAMERA);
                    camera.open(value->ui(()->note(value,false)));
                    diag.mark(LIST);
                    ui(()->note("正在读取相册目录…",false));
                    List<Photo> files=camera.list();
                    if(files.isEmpty())diag.mark(EMPTY);
                    if(sourceKey==null)sourceKey=camera.source();
                    showGallery(files,"");
                }catch(Exception e){fail(CAMERA_FAIL,e);}
            });
        }
    }

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);initWindow();
        app=(XTLink)getApplication();
        diag=XTLink.log(this);
        diag.begin(OPEN);
        usb=getSystemService(UsbManager.class);connectivity=getSystemService(ConnectivityManager.class);
        IntentFilter filter=new IntentFilter(USB_ACTION);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(permission,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(permission,filter);
        usbPermissionReceiver=true;
        pairs=new PairingStore(this);
        onOpen=pairs.paired() && pairs.automatic();
        home();
    }
    @Override protected void onResume(){
        super.onResume();foreground=true;
        handler.removeCallbacks(expire);
        if(seeking){handler.removeCallbacks(findWifi);findWifi.run();}
        if(parked){
            handler.removeCallbacks(parkTick);
            parkTick.run();
        }else if(gallery!=null)gallery.resume();
        if(onOpen){
            onOpen=false;
            if(active==null && automatic==null && !seeking && !choosingFolder && pendingUsb==null
                    && pairs.paired() && pairs.automatic())startBluetooth(false,true);
        }
    }
    @Override protected void onPause(){
        foreground=false;
        if(field!=null)field.background();
        super.onPause();
    }
    void field(Session session,boolean remote){
        if(session!=active || session.stopped || field!=null || !foreground)return;
        if(gallery!=null){gallery.dismiss();gallery=null;}
        field=new RemotePanel(this,session,remote);
        field.show();
    }
    @Override protected void onStop(){
        super.onStop();
        // Returning from the system connection dialog is part of the same attempt.
        if(active==null && automatic==null && pendingUsb==null && !choosingFolder && !seeking)onOpen=true;
        scheduleIdleDisconnect();
    }
    void scheduleIdleDisconnect(){
        handler.removeCallbacks(expire);
        if(!foreground && !parked && (active!=null || automatic!=null) && (active==null || !active.transferring))
            handler.postDelayed(expire,60000);
    }
    private final Runnable expire=()->{
        if(!foreground && (active!=null || automatic!=null) && (active==null || !active.transferring)){
            diag.mark(IDLE_CLOSE);
            end("后台闲置超过一分钟，已断开。",false);
            onOpen=true;
        }
    };
    @Override protected void onDestroy(){
        seeking=false;
        if(field!=null)field.dispose();
        if(gallery!=null)gallery.dismiss();
        if(active!=null)active.close();
        active=null;
        if(automatic!=null)automatic.close();
        automatic=null;
        handler.removeCallbacksAndMessages(null);
        if(usbPermissionReceiver)unregisterReceiver(permission);
        super.onDestroy();
    }
    @Override public void onBackPressed(){
        if(field!=null){field.finish();return;}
        if(parked){moveTaskToBack(true);return;}
        if(gallery!=null){gallery.back();return;}
        if(active!=null || seeking || automatic!=null){end("已取消连接",false);return;}
        super.onBackPressed();
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration c){
        super.onConfigurationChanged(c);
        if(field!=null)field.resize();
        if(gallery!=null)gallery.resize();
    }
    void keepScreen(boolean keep){
        if(keep)getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    void park(){
        if(gallery==null || parked)return;
        diag.mark(PARK);parked=true;parkedUntil=SystemClock.elapsedRealtime()+60000;
        handler.removeCallbacks(expire);
        keepScreen(false);home();parkTick.run();
    }
    private final Runnable parkTick=new Runnable(){
        @Override public void run(){
            if(!parked || gallery==null)return;
            long left=parkedUntil-SystemClock.elapsedRealtime();
            if(left<=0){
                diag.mark(IDLE_CLOSE);
                end("首页停留已满一分钟，已断开连接。",false);
                onOpen=!foreground;return;
            }
            connectButton.setText("返回胶卷  ·  "+((left+999)/1000)+" 秒");
            handler.postDelayed(this,Math.min(1000,left));
        }
    };
    private void returnToGallery(){
        if(!parked || gallery==null)return;
        if(SystemClock.elapsedRealtime()>=parkedUntil){parkTick.run();return;}
        handler.removeCallbacks(parkTick);parked=false;diag.mark(RETURN);
        keepScreen(true);gallery.reattach();
    }
    void end(String text,boolean error){
        nextTool=0;
        parked=false;handler.removeCallbacks(parkTick);
        if(!error)diag.mark(gallery==null?CANCEL:DISCONNECT);
        seeking=false;handler.removeCallbacks(findWifi);handler.removeCallbacks(expire);
        if(field!=null){field.dispose();field=null;}
        if(gallery!=null)gallery.dismiss();
        gallery=null;
        Session s=active;active=null;
        if(s!=null)s.close();
        AutoLink link=automatic;automatic=null;
        if(link!=null)link.close();
        keepScreen(false);home();note(text,error);
    }
    static String message(Exception e){
        if(e instanceof ConnectException || e instanceof NoRouteToHostException || e instanceof SocketTimeoutException)
            return "未连到相机。请在相机重新打开「无线通信」，并在手机 WLAN 里选择相机网络。";
        if(e instanceof EOFException)return "相机已断开，请重新打开无线通信。";
        if(e instanceof SecurityException)return "访问被系统阻止，请检查本地网络或 USB 权限后重试。";
        String m=e.getMessage();
        return m!=null && m.length()>0 && m.length()<180?m:"未完成连接，请确认相机状态后重试。";
    }
    void note(String message,boolean alert){
        if(homeStatus==null)return;
        homeStatus.setText(message);homeStatus.setTextColor(alert?ALERT:GREEN);
        homeStatus.setVisibility(message.isEmpty()?View.GONE:View.VISIBLE);
    }
    private void home(){
        root.removeAllViews();
        LinearLayout page=scrollPage();
        LinearLayout head=row();add(page,head,0);
        ImageView icon=new ImageView(this);icon.setImageResource(R.drawable.app_icon);head.addView(icon,dp(39),dp(39));
        LinearLayout brand=col();head.addView(brand);pad(brand,9,0);
        TextView name=text("映渡",20,INK,true);name.setLetterSpacing(.05f);brand.addView(name);
        TextView sub=text("XT LINK",9,GREEN,true);sub.setLetterSpacing(.14f);brand.addView(sub);
        LinearLayout menu=row();menu.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);flex(head,menu,0);
        utility(menu,"日志反馈",Glyph.Mark.FEEDBACK,v->showFeedback());
        utility(menu,"使用帮助",Glyph.Mark.HELP,v->help());

        LinearLayout panel=col();panel.setBackground(shape(DARK,24));
        add(page,panel,12);
        add(panel,new CameraArt(this),0);
        LinearLayout cover=col();cover.setPadding(dp(17),0,dp(17),dp(16));
        add(panel,cover,-23);
        LinearLayout top=row();add(cover,top,0);
        TextView type=text("FUJIFILM  X-T3",16,WHITE,true);type.setLetterSpacing(.045f);flex(top,type,0);
        boolean paired=pairs.paired();
        TextView state=text(parked?"已连接":paired?"已配对":"未配对",12,paired||parked?LIME:WHITE,true);
        state.setBackground(shape(0x22ffffff,16));pad(state,10,5);
        leading(state,parked?Glyph.Mark.CAMERA:Glyph.Mark.BLUETOOTH,16,4);top.addView(state);
        String tip=parked?active.mode+"  ·  一分钟内返回，保留选图和浏览位置":
                paired?(pairs.automatic()?"相机开机时，打开映渡自动连接":"请开启相机和蓝牙，再点连接")
                :"配对后，打开映渡尝试自动连接";
        TextView intro=text(tip,13,0xffe0eee7,false);add(cover,intro,7);
        connectButton=action(paired?"连接已配对相机":"首次配对",LIME,INK,v->{
            if(parked){returnToGallery();return;}
            if(active!=null || seeking || automatic!=null){end("已取消连接",false);return;}
            if(pairs.paired())startBluetooth(false,false);else pairingHelp();
        });
        connectButton.setTextSize(17);connectButton.setMinHeight(dp(52));add(cover,connectButton,13);
        homeStatus=text("",14,GREEN,false);homeStatus.setVisibility(View.GONE);
        homeStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        homeStatus.setBackground(shape(WHITE,14));pad(homeStatus,15,12);add(page,homeStatus,10);

        if(parked){
            TextView disconnect=action("断开连接",WHITE,ALERT,v->{if(parked && gallery!=null)gallery.exit();});
            add(page,disconnect,12);
            TextView tipText=text("倒计时结束后自动断开。未开始保存的选图会清空，已开始的传输任务可在下次连接时恢复。",13,MUTED,false);
            add(page,tipText,14);
            return;
        }
        LinearLayout fast=row();add(page,fast,12);
        TextView studio=action("照片工坊",WHITE,GREEN,v->{if(idle())studio(null);});
        TextView capture=action("拍摄与同步",PALE,GREEN,v->{if(idle())shooting();});
        if(getResources().getConfiguration().screenWidthDp>=360 && getResources().getConfiguration().fontScale<=1.1f){
            leading(studio,Glyph.Mark.STUDIO,19,6);leading(capture,Glyph.Mark.CAMERA,19,6);
        }else {pad(studio,3,6);pad(capture,3,6);studio.setTextSize(14);capture.setTextSize(14);}
        flex(fast,studio,0);flex(fast,capture,9);
        TextView section=text("更多连接方式",16,INK,true);section.setAccessibilityHeading(true);add(page,section,17);
        LinearLayout routes=col();routes.setBackground(shape(WHITE,20));routes.setClipToOutline(true);add(page,routes,10);
        route(routes,Glyph.Mark.CAMERA,"手动连接 X-T3","回放时开启「无线通信」",()->connectWifi(false));
        if(paired)route(routes,Glyph.Mark.SETTINGS,"配对管理","自动连接、配对与 Wi-Fi",this::managePair);
        else route(routes,Glyph.Mark.WIFI,"选择相机 Wi-Fi","在系统面板选择相机热点",()->connectWifi(true));
        route(routes,Glyph.Mark.USB,"USB 直连","相机设为 USB 读卡器模式",this::usbConnect);
        route(routes,Glyph.Mark.CARD,"读卡器导入","选择卡内 DCIM 文件夹",this::chooseFolder);
        LinearLayout storage=row();add(page,storage,10);
        TextView path=text("保存至 Pictures/XTLink",12,MUTED,false);flex(storage,path,0);
        TextView manage=action("传图管理",0,GREEN,v->{if(idle())manageImports();});manage.setTextSize(13);
        pad(manage,6,4);storage.addView(manage);
        app.maintenance.execute(()->{
            long n=app.imports.count(false);
            if(n>0)handler.post(()->{
                if(path.isAttachedToWindow() && !parked)path.setText("待续传 "+n+" 张  ·  重连后恢复");
            });
        });
    }
    private void shooting(){
        new AlertDialog.Builder(this).setTitle("连接后打开")
                .setItems(new String[]{"无线监视器  ·  对焦与拍照","拍完自动传  ·  新 JPEG","机身精选  ·  星级与保护"},(d,i)->{
                    if(!idle())return;
                    nextTool=i+1;
                    if(pairs.paired())startBluetooth(false,false);
                    else connectWifi(false);
                }).setNegativeButton("取消",null)
                .setNeutralButton("说明",(d,i)->new AlertDialog.Builder(this).setTitle("拍摄与同步")
                        .setMessage("已配对时使用蓝牙连接。未配对时，请在机身开启无线通信，并加入相机 Wi-Fi。相机打开后也可从胶卷右上角的「工具」进入。")
                        .setPositiveButton("知道了",null).show()).show();
    }
    boolean visible(){return foreground && !isFinishing() && !isDestroyed();}
    void studio(java.util.ArrayList<Uri> photos){
        Intent start=new Intent(this,StudioActivity.class);
        if(photos!=null)start.putParcelableArrayListExtra(StudioActivity.PHOTOS,photos);
        startActivityForResult(start,STUDIO);
    }
    private void manageImports(){
        TextView current=connectButton;
        app.maintenance.execute(()->{
            long count=app.imports.count(true),pending=app.imports.count(false),bytes=app.thumbs.size();
            handler.post(()->{
                if(isFinishing() || isDestroyed() || current!=connectButton || !idle())return;
                String[] entries={String.format(java.util.Locale.CHINA,"清理缩略图    %.1f MB",bytes/1048576d),
                        "清空待续传列表    "+(pending<0?"读取失败":pending+" 张"),
                        "清除已保存标记    "+(count<0?"读取失败":count+" 张"),"最近连接耗时"};
                TextView title=text("传图管理",19,INK,true);pad(title,22,16);
                new AlertDialog.Builder(this).setCustomTitle(title)
                        .setItems(entries,(dialog,i)->{if(i==3)showTimings();else confirmClear(i,entries[i]);})
                        .setNeutralButton("记录说明",(d,i)->new AlertDialog.Builder(this).setTitle("本机传图记录")
                                .setMessage("缩略图仅缓存在此手机，最多约 64 MB，可随时清理。大图预览临时保留最近一张，保存或断开后清理。\n\n"+
                                        "映渡 1.4 起用来源和照片信息的摘要记录已导入文件及未完成的任务。只核对本应用保存的相册文件。换卡或换连接方式后，请核对选图。\n\n"+
                                        "清理这些记录不会删除相册里的照片，也不会改动存储卡。记录、缓存和照片不会随日志提交。")
                                .setPositiveButton("知道了",null).show())
                        .setNegativeButton("关闭",null).show();
            });
        });
    }
    void showTimings(){
        new AlertDialog.Builder(this).setTitle("连接耗时").setMessage(diag.timings()).setPositiveButton("关闭",null).show();
    }
    private void confirmClear(int option,String title){
        String reason=option==0?"将同时清理目录缓存。下次浏览时需要重新读取缩略图。":option==1?"下次连接时，需要重新选择未完成的照片。":
                "下次使用「选未存」时，之前的照片也可能被选中。";
        new AlertDialog.Builder(this).setTitle(title).setMessage(reason+"\n已存入手机和相机的照片都会保留。")
                .setPositiveButton("确认清理",(d,i)->{
                    if(!idle())return;
                    app.maintenance.execute(()->{
                        boolean ok=option==0?(app.thumbs.clear() & DirectoryCache.clear(app)):app.imports.clear(option==2);
                        handler.post(()->{
                            if(isFinishing() || isDestroyed())return;
                            if(active==null && automatic==null && !seeking)home();
                            toast(ok?"已清理本机记录":"部分记录未能清理，请重试");
                        });
                    });
                }).setNegativeButton("取消",null).show();
    }
    private void utility(LinearLayout menu,String title,Glyph.Mark icon,View.OnClickListener click){
        TextView label=action(title,0,GREEN,click);label.setTextSize(13);pad(label,7,5);
        android.content.res.Configuration config=getResources().getConfiguration();
        if(config.screenWidthDp>=360 && config.fontScale<=1.1f){
            leading(label,icon,18,5);menu.addView(label);
        }else flex(menu,label,0);
    }
    private void route(LinearLayout parent,Glyph.Mark mark,String title,String description,Runnable start){
        if(parent.getChildCount()>0){
            View divider=new View(this);divider.setBackgroundColor(0xffebefea);
            LinearLayout.LayoutParams line=new LinearLayout.LayoutParams(-1,dp(1));
            line.leftMargin=dp(61);line.rightMargin=dp(14);parent.addView(divider,line);
        }
        LinearLayout item=row();item.setBackground(ripple(0,0));pad(item,14,11);add(parent,item,0);
        ImageView symbol=new ImageView(this);symbol.setImageDrawable(new Glyph(mark,dp(21),GREEN));
        symbol.setBackground(shape(PALE,12));symbol.setScaleType(ImageView.ScaleType.CENTER);
        item.addView(symbol,dp(36),dp(36));
        LinearLayout copy=col();flex(item,copy,11);
        TextView label=text(title,15,INK,true);add(copy,label,0);
        add(copy,text(description,12,MUTED,false),4);
        ImageView arrow=new ImageView(this);arrow.setImageDrawable(new Glyph(Glyph.Mark.NEXT,dp(18),MUTED));
        item.addView(arrow,dp(18),dp(18));
        View.OnClickListener click=v->{if(idle())start.run();};
        item.setOnClickListener(click);label.setOnClickListener(click);
        item.setContentDescription(title+"，"+description);item.setFocusable(true);
        copy.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        label.setFocusable(false);
    }
    private void showFeedback(){
        if(!parked && !idle())return;
        startActivityForResult(new Intent(this,FeedbackActivity.class),FEEDBACK);
    }
    private boolean idle(){
        if(active==null && !seeking && automatic==null)return true;
        toast("请先取消当前连接");return false;
    }
    private void pairingHelp(){
        String auth=Build.VERSION.SDK_INT>=33?"请允许「附近设备」权限。":"此安卓版本需要打开定位并允许精确位置权限才能搜索附近设备，映渡不记录位置。";
        new AlertDialog.Builder(this).setTitle("首次连接 X-T3").setMessage(
            "先退出 XApp 等相机应用，打开手机蓝牙和 Wi-Fi。\n\n相机开机后，进入「连接设定 → 蓝牙/智能手机设置 → 配对注册」，保持此画面。\n\n"+
            "在下方开始查找，选择自己的机身，再按相机和手机提示确认。"+auth+"\n\n配对成功后默认在打开映渡时连接，可在「配对管理」关闭。")
            .setPositiveButton("开始查找",(d,i)->{if(idle())startBluetooth(true,false);})
            .setNegativeButton("取消",null).show();
    }
    private void managePair(){
        String option=pairs.automatic()?"关闭自动连接":"开启自动连接";
        new AlertDialog.Builder(this).setTitle("X-T3 配对管理")
            .setItems(new String[]{option,"重新配对","忘记此相机","打开系统 Wi-Fi 面板"},(d,i)->{
                if(i==0){pairs.automatic(!pairs.automatic());home();}
                else if(i==1)pairingHelp();
                else if(i==2)new AlertDialog.Builder(this).setTitle("忘记 X-T3？")
                    .setMessage("仅清除映渡的配对记录。已保存的照片和相机设置会保留。")
                    .setPositiveButton("忘记",(dialog,which)->{pairs.forget();home();})
                    .setNegativeButton("取消",null).show();
                else connectWifi(true);
            }).show();
    }
    private void startBluetooth(boolean initial,boolean onLaunch){
        keepScreen(true);connectButton.setText("取消连接");
        diag.begin(initial?PAIR:onLaunch?AUTO:RECONNECT);
        automatic=new AutoLink(this,pairs,initial);
        automatic.start(onLaunch);
    }
    @Override public void onRequestPermissionsResult(int code,String[] perms,int[] results){
        super.onRequestPermissionsResult(code,perms,results);
        if(code==AutoLink.PERMISSION && automatic!=null)automatic.proceed();
    }
    void beginAuto(AutoLink link,Network network,boolean xapp){
        if(automatic!=link || active!=null)return;
        diag.mark(CONNECTED);diag.mark(xapp?XAPP:CLASSIC);
        note("已加入相机 Wi-Fi，正在打开相册…",false);
        active=new Session("蓝牙直连");active.sourceKey=link.source;active.run(null,network,xapp);
    }
    private void help(){
        new AlertDialog.Builder(this).setTitle("连接你的 X-T3").setMessage(
            "首次配对  打开机身的「配对注册」，点映渡的「首次配对」，选择自己的相机并按提示确认。显示 XT Link 时授予连接许可。\n\n"+
            "再次使用  确认相机已开机且蓝牙开启，配对目标为 XT Link。打开映渡，等待蓝牙启动热点。若安卓提示是否连接，请点允许。X-T3 不支持从关机状态开启 Wi-Fi，休眠时请半按快门。\n\n"+
            "手动连接  从机身回放菜单打开「无线通信」，再点「手动连接 X-T3」，选择相机 Wi-Fi 并保留无互联网连接。\n\n"+
            "导入照片  点按或横滑选图，长按 JPEG 可看大图。点「筛选」按日期、格式或保存状态挑选，点「选未存」选中当前范围内尚未导入的照片。需要时才会读取整张卡的目录。\n\n"+
            "快速返回  胶卷左上角的「首页」保留连接一分钟。「断开」立即结束连接。中断后通过同一方式重连，点「续传」核对待传照片。未传完的单张会从头开始。缺少日期或无法区分的文件请手动选择。\n\n"+
            "照片尺寸  要全尺寸 JPEG，请在相机的连接设定中关闭「调手机图尺寸」。无线模式以机身提供的文件为准，RAF 建议用读卡器。\n\n"+
            "USB 直连需支持 OTG 的手机和数据线。先在「连接设定 → 连接模式」选择 USB 读卡器，再关机、接线并开机。如安卓把相机显示为磁盘，请用「读卡器导入」。\n\n"+
            "视频与双卡  视频保存到 Movies/XTLink，超过 4 GB 推荐读卡器。USB 可在筛选中选择存储区。无线连接点「工具」切换回放卡，机身未开放时请长按相机回放键选卡后重连。\n\n"+
            "机身精选  在胶卷的「工具」里读取星级或查看已保护文件，星级读取会传输文件头。连接时如果相机明确进入发送模式，映渡会询问是否接收队列。\n\n"+
            "拍摄与同步  这些功能仍需真机验证。自动传只在当前前台会话接收新增 JPEG。若相机在相册模式锁住快门，可在监视器勾选拍后导入。使用 AF-S 单张拍摄，焦点方框表示请求位置。机身是否合焦、参数是否生效和快门结果都以实际拍摄为准。\n\n"+
            "照片工坊  从手机多选 JPEG，或在工具中保存后进入。预览按住看原图，最多批量处理 100 张。副本另存至 Pictures/XTLink/Studio，不会替换原文件。需要保留署名时可在工坊填写。\n\n"+
            "连接耗时  胶卷点工具，首页点传图管理。若连接过慢，可查看本次各阶段耗时。\n\n"+
            "传输时保持应用在前台。遇到问题，回首页点「日志反馈」。写一句话，检查日志后优先选 GitCode，也可选 GitHub。点击后只向所选网站传递问题和日志，登录提交后内容公开。\n\n映渡 "+XTLink.VERSION)
            .setNeutralButton("照片来源",(d,i)->photoCredit())
            .setPositiveButton("知道了",null).show();
    }
    private void photoCredit(){
        TextView info=text("",15,INK,false);pad(info,22,16);
        info.setText(android.text.Html.fromHtml(
            "<b>X-T3-3.jpg</b> · Raphaell77<br><br>"+
            "首页采用 Wikimedia Commons 提供的缩放版实拍照片。应用在显示时叠加圆角和底部渐变，照片及其显示改编沿用 CC BY-SA 4.0。<br><br>"+
            "<a href=\"https://commons.wikimedia.org/wiki/File:X-T3-3.jpg\">查看原作</a>　　 "+
            "<a href=\"https://creativecommons.org/licenses/by-sa/4.0/\">查看许可</a>",
            android.text.Html.FROM_HTML_MODE_COMPACT));
        info.setLinkTextColor(GREEN);
        info.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        ScrollView scroll=new ScrollView(this);scroll.addView(info);
        new AlertDialog.Builder(this).setTitle("照片来源").setView(scroll)
            .setPositiveButton("关闭",null).show();
    }
    private Network cameraWifi(){
        if(connectivity==null)return null;
        for(Network network:connectivity.getAllNetworks()){
            NetworkCapabilities caps=connectivity.getNetworkCapabilities(network);
            if(caps==null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))continue;
            LinkProperties lp=connectivity.getLinkProperties(network);
            if(lp==null)continue;
            for(LinkAddress link:lp.getLinkAddresses()){
                InetAddress ip=link.getAddress();
                if(ip instanceof Inet4Address && ip.getHostAddress().startsWith("192.168.0.")
                        && !ip.getHostAddress().equals("192.168.0.1"))return network;
            }
        }
        return null;
    }
    private final Runnable findWifi=new Runnable(){
        @Override public void run(){
            if(!seeking || !foreground)return;
            if(SystemClock.elapsedRealtime()>waitUntil){diag.mark(WIFI_TIMEOUT);end("尚未加入相机网络。请确认无线通信仍开启，再点连接。",true);return;}
            try{
                Network wifi=cameraWifi();
                if(wifi!=null){
                    begin("Wi-Fi",null,wifi);return;
                }
            }catch(RuntimeException e){diag.problem(WIFI_FAIL,e);end(message(e),true);return;}
            handler.postDelayed(this,650);
        }
    };
    private void connectWifi(boolean manual){
        diag.begin(MANUAL_WIFI);
        try{
            Network wifi=manual?null:cameraWifi();
            if(wifi!=null){begin("Wi-Fi",null,wifi);return;}
            seeking=true;waitUntil=SystemClock.elapsedRealtime()+60000;
            connectButton.setText("取消等待");
            note("请选择相机屏幕上的 Wi-Fi，保留无互联网连接，然后返回映渡。",false);
            try{startActivity(new Intent(Settings.Panel.ACTION_WIFI));}
            catch(ActivityNotFoundException e){startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));}
            handler.postDelayed(findWifi,800);
        }catch(RuntimeException e){diag.problem(WIFI_FAIL,e);end(message(e),true);}
    }
    private void begin(String mode,Camera source,Network network){
        seeking=false;handler.removeCallbacks(findWifi);
        keepScreen(true);note("正在连接 X-T3…",false);connectButton.setText("取消连接");
        if(network!=null)diag.mark(CONNECTED);
        active=new Session(mode);active.run(source,network,false);
    }
    private void startUsb(UsbDevice d){begin("USB",new UsbCamera(usb,d),null);}
    private void usbConnect(){
        diag.begin(USB);
        try{
            UsbDevice d=UsbCamera.find(usb);
            if(d==null){diag.mark(USB_MISSING);note("未识别到 USB 相机。请检查机身连接模式和手机 OTG，若已挂载磁盘请选择读卡器导入。",true);return;}
            if(usb.hasPermission(d)){startUsb(d);return;}
            pendingUsb=d;
            Intent intent=new Intent(USB_ACTION).setPackage(getPackageName());
            PendingIntent result=PendingIntent.getBroadcast(this,0,intent,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            usb.requestPermission(d,result);
        }catch(RuntimeException e){diag.problem(USB_FAIL,e);note(message(e),true);}
    }
    private void chooseFolder(){
        try{
            Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            choosingFolder=true;
            startActivityForResult(intent,FOLDER);
        }catch(ActivityNotFoundException e){choosingFolder=false;note("系统未提供文件夹选择器，请尝试 USB 直连。",true);}
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==FEEDBACK || code==STUDIO){onOpen=false;return;}
        if(code==FOLDER)choosingFolder=false;
        if(code==FOLDER && result==RESULT_OK && data!=null && data.getData()!=null && active==null){
            diag.begin(CARD);
            begin("读卡器",new CardFolder(getContentResolver(),data.getData()),null);
        }
    }
}

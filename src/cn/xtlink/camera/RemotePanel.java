package cn.xtlink.camera;

import android.graphics.*;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static cn.xtlink.camera.Ui.*;
import static cn.xtlink.camera.Diagnostics.Event.*;

/** One foreground session. Commands and gallery reads never contend on different executors. */
final class RemotePanel implements Watch.Observer {
    private final MainActivity a;
    private final MainActivity.Session session;
    private final boolean remote,queue;
    private final FujiWifi wifi;
    private final Watch watch;
    private final List<TextView> commands=new ArrayList<>();
    private final AtomicBoolean pendingFrame=new AtomicBoolean();
    private volatile LiveView stream;
    private volatile Thread reader;
    private volatile boolean disposed,leaving,background;
    private volatile long lastFrame=-1;
    private boolean busy,started,ready,working,canReceive;
    private int shots,received,checks;
    private long lastShot=-10000,opened;
    private TextView label,state,note,done,values,shutter,total,readNow,isoButton;
    private android.app.AlertDialog sensitivity;
    private CheckBox automatic;
    private Finder image;
    private LinearLayout layout,actions;
    private ScrollView scroll;
    private final Runnable tick=this::tick,monitor=this::monitor;

    RemotePanel(MainActivity a,MainActivity.Session s,boolean remote){
        this.a=a;session=s;this.remote=remote;queue=s.camera.onCameraQueue();
        wifi=s.camera instanceof FujiWifi?(FujiWifi)s.camera:null;
        watch=new Watch(a,s,this);
    }
    void show(){
        a.root.removeAllViews();
        LinearLayout page=a.col();page.setBackgroundColor(remote?0xff0c1b18:PAPER);
        a.root.addView(page,-1,-1);
        LinearLayout bar=a.row();a.pad(bar,8,4);a.add(page,bar,0);
        int fg=remote?WHITE:INK;
        done=a.action("胶卷",0,remote?LIME:GREEN,v->finish());a.leading(done,Glyph.Mark.BACK,18,2);bar.addView(done);
        label=a.text(remote?"无线监视器":queue?"机身发送":"拍完自动传",17,fg,true);
        label.setGravity(Gravity.CENTER);a.flex(bar,label,0);
        TextView exit=a.action("断开",0,remote?0xffffbfa8:ALERT,v->a.end("已断开连接，已保存的文件会保留。",false));bar.addView(exit);
        layout=a.col();page.addView(layout,new LinearLayout.LayoutParams(-1,0,1));
        scroll=new ScrollView(a);actions=a.col();scroll.addView(actions,-1,-2);
        a.pad(actions,16,8);
        if(remote)remoteUi();else watchUi();
        layout.addView(scroll);resize();
        if(remote)openRemote();else openReceiver();
    }
    void resize(){
        if(!remote){
            scroll.setLayoutParams(new LinearLayout.LayoutParams(-1,-1));return;
        }
        android.content.res.Configuration c=a.getResources().getConfiguration();
        boolean wide=c.screenWidthDp>=580 && c.screenWidthDp>c.screenHeightDp;
        layout.setOrientation(wide?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        image.setLayoutParams(new LinearLayout.LayoutParams(wide?0:-1,wide?-1:0,1));
        scroll.setLayoutParams(new LinearLayout.LayoutParams(wide?a.dp(298):-1,wide?-1:
                Math.max(a.dp(175),Math.min(a.dp(380),a.dp(c.screenHeightDp*.49f)))));
    }
    private TextView control(String text,View.OnClickListener job){
        TextView button=a.action(text,0xff1d352f,WHITE,job);
        button.setTextSize(14);a.pad(button,6,6);commands.add(button);return button;
    }
    private void remoteUi(){
        image=new Finder(a,(x,y)->perform(AF,()->wifi.focus(x,y),"已请求对焦，方框标记所选位置",()->image.point(x,y)));
        layout.addView(image);
        state=a.text("正在连接取景通道…",13,LIME,true);state.setGravity(Gravity.CENTER);a.add(actions,state,0);
        values=a.text("曝光参数以相机为准",14,WHITE,true);values.setGravity(Gravity.CENTER);a.add(actions,values,6);
        LinearLayout keys=a.row();a.add(actions,keys,10);
        a.flex(keys,control("解锁对焦",v->perform(AF,wifi::unlockFocus,"已发送解锁请求",()->image.point(0,0))),0);
        shutter=a.action("拍照",LIME,INK,v->capture());
        shutter.setTextSize(19);shutter.setMinHeight(a.dp(60));commands.add(shutter);a.flex(keys,shutter,8);
        TextView grid=a.action("隐藏网格",0xff1d352f,WHITE,v->{
            image.thirds=!image.thirds;image.invalidate();
            ((TextView)v).setText(image.thirds?"隐藏网格":"显示网格");
        });
        a.pad(grid,4,6);grid.setTextSize(14);a.flex(keys,grid,8);
        automatic=new CheckBox(a);automatic.setText("拍后导入 JPEG 并返回胶卷");
        automatic.setTextColor(WHITE);automatic.setTextSize(14);automatic.setMinHeight(a.dp(46));
        automatic.setButtonTintList(android.content.res.ColorStateList.valueOf(LIME));
        LinearLayout toggles=a.row();a.add(actions,toggles,4);
        automatic.setEnabled(false);a.flex(toggles,automatic,0);
        isoButton=control("ISO",v->isoPicker());isoButton.setVisibility(View.GONE);toggles.addView(isoButton);
        note=a.text("轻点画面对焦。机身拨盘可能限制调节。",13,0xffc2d5cc,false);
        note.setGravity(Gravity.CENTER);a.add(actions,note,1);
        LinearLayout row=a.row();a.add(actions,row,9);
        step(row,"快门",FujiWifi.Control.SPEED,0);
        step(row,"光圈",FujiWifi.Control.APERTURE,7);
        step(row,"曝光补偿",FujiWifi.Control.COMPENSATION,7);
        a.add(actions,a.text("返回胶卷将结束取景。曝光调整会保留在机身上。",12,0xffb1c5bb,false),10);
        updateControls();
    }
    private void isoPicker(){
        if(!fresh() || busy)return;
        int[] choices=wifi.availableIso();
        String[] names=new String[choices.length];
        for(int i=0;i<names.length;i++)names[i]="ISO "+choices[i];
        sensitivity=new android.app.AlertDialog.Builder(a).setTitle("机身允许的固定 ISO")
                .setItems(names,(d,i)->perform(STEP,()->wifi.setIso(choices[i]),"已请求 ISO "+choices[i],null))
                .setNegativeButton("取消",null).show();
    }
    private void step(LinearLayout row,String key,FujiWifi.Control control,int gap){
        LinearLayout group=a.col();a.flex(row,group,gap);
        TextView name=a.text(key,13,WHITE,true);name.setGravity(Gravity.CENTER);a.add(group,name,0);
        LinearLayout pair=a.row();a.add(group,pair,6);
        for(int i=0;i<2;i++){
            boolean up=i==1;
            TextView move=control(up?"+":"−",v->perform(STEP,()->wifi.adjust(control,up),
                    "已发送"+key+(up?"增加一步":"减少一步")+"请求",null));
            move.setContentDescription(key+(up?"增加一步":"减少一步"));
            move.setTextSize(21);move.setMinWidth(0);a.flex(pair,move,up?4:0);
        }
    }
    private void watchUi(){
        LinearLayout hero=a.col();hero.setBackground(a.shape(DARK,24));a.pad(hero,22,24);a.add(actions,hero,6);
        String mode=queue?"机身已选 JPEG":"仅接收新 JPEG";
        TextView detail=a.text(session.mode+"     /     "+mode,13,LIME,true);a.add(hero,detail,0);
        total=a.text("0",54,WHITE,true);a.add(hero,total,20);
        a.add(hero,a.text("张已存入 Pictures/XTLink",14,WHITE,false),0);
        state=a.text("正在核对相机目录…",15,LIME,true);a.add(hero,state,22);
        note=a.text("首次核对期间请稍候",14,MUTED,false);a.add(actions,note,16);
        readNow=a.action("立即检查",PALE,GREEN,v->monitor());readNow.setEnabled(false);a.add(actions,readNow,18);
        a.add(actions,a.action("停止并返回胶卷",DARK,WHITE,v->finish()),10);
        a.add(actions,a.text(queue?"每次只接收机身提供的下一张。重复或无拍摄时间的文件请手动核对。":
                "保持映渡在前台，约每 4 秒检查一次。若无法按下机身快门，请停止接收，改用无线监视器的「拍后导入」。",14,MUTED,false),18);
    }

    @Override public boolean cancelled(){return disposed || session.stopped || background || leaving && !remote;}
    @Override public void status(String text){session.ui(()->{if(!disposed)state.setText(text);});}
    @Override public void saved(){
        a.diag.mark(SYNC_SAVED);
        session.ui(()->{if(!disposed){received++;if(total!=null)total.setText(String.valueOf(received));}});
    }
    private void openReceiver(){
        a.diag.mark(SYNC_ON);working=true;
        session.worker.execute(()->{
            try{
                List<Photo> list=session.camera.refresh();
                watch.arm(list);
                if(queue && !cancelled())watch.receive(list);
                session.ui(()->{
                    if(disposed || leaving)return;
                    started=true;working=false;readNow.setEnabled(true);
                    state.setText(queue?"等待机身下一张":"已准备好，可以拍摄了");
                    note.setText(queue?"正在读取机身队列":"开始前的旧照片不会自动导入");
                    a.handler.postDelayed(monitor,queue?1200:4000);
                });
            }catch(Exception e){receiverProblem(e);}
        });
    }
    private void monitor(){
        if(disposed || leaving || !started || working)return;
        a.handler.removeCallbacks(monitor);working=true;readNow.setEnabled(false);
        state.setText("正在检查…");
        session.worker.execute(()->{
            try{
                List<Photo> files=session.camera.refresh();
                int n=watch.receive(files);
                session.ui(()->{
                    if(disposed || leaving)return;
                    working=false;readNow.setEnabled(true);checks++;
                    if(queue && files.isEmpty()){finish();return;}
                    state.setText(n>0?"刚刚已保存 "+n+" 张":queue?"等待机身下一张":"等待新照片");
                    note.setText("已检查 "+checks+" 次  ·  "+(n==0?"本次没有新文件":"保持前台即可继续接收"));
                    a.handler.postDelayed(monitor,queue && n>0?1200:4000);
                });
            }catch(Exception e){receiverProblem(e);}
        });
    }
    private void receiverProblem(Exception e){
        if(cancelled())return;
        if(e instanceof SocketException || e instanceof EOFException){session.fail(SYNC_FAIL,e);return;}
        a.diag.problem(SYNC_FAIL,e);
        session.ui(()->{
            if(disposed || leaving)return;
            working=false;started=false;state.setText("接收已暂停");
            readNow.setVisibility(View.GONE);note.setText(MainActivity.message(e));note.setTextColor(ALERT);
        });
    }

    private void openRemote(){
        a.diag.mark(LIVE);
        session.worker.execute(()->{
            try{
                // Files can arrive while the album is open. Recheck the current card before arming.
                try{watch.arm(wifi.refresh());canReceive=true;}
                catch(SocketException | EOFException lost){throw lost;}
                catch(IOException noBaseline){a.diag.problem(SYNC_FAIL,noBaseline);canReceive=false;}
                if(cancelled() || leaving)return;
                LiveView openedStream=wifi.startLive();stream=openedStream;
                if(disposed || leaving){openedStream.stop();return;}
                session.ui(()->{
                    if(disposed || leaving)return;
                    opened=SystemClock.elapsedRealtime();started=true;
                    state.setText("取景通道已连接，等待首帧");
                    if(wifi.availableIso().length>0)isoButton.setVisibility(View.VISIBLE);
                    if(!canReceive)automatic.setText("未能核对原有照片，拍后请手动导入");
                    a.handler.postDelayed(tick,1200);
                });
                reader=new Thread(()->readFrames(openedStream),"XTLink-view");
                reader.start();
            }catch(Exception e){session.fail(LIVE_FAIL,e);}
        });
    }
    private void readFrames(LiveView source){
        try{
            long last=-1000;
            while(!disposed && !leaving && source.next()){
                long now=SystemClock.elapsedRealtime();
                if(now-last<40 || !pendingFrame.compareAndSet(false,true))continue;
                last=now;
                BitmapFactory.Options opt=new BitmapFactory.Options();
                opt.inJustDecodeBounds=true;
                BitmapFactory.decodeByteArray(source.bytes(),source.offset(),source.length(),opt);
                if(opt.outWidth<1 || opt.outHeight<1 || opt.outWidth>8192 || opt.outHeight>8192)
                    throw new IOException("相机取景画面尺寸无效");
                opt.inSampleSize=1;
                while(Math.max(opt.outWidth,opt.outHeight)/opt.inSampleSize>1600)opt.inSampleSize*=2;
                opt.inJustDecodeBounds=false;opt.inPreferredConfig=Bitmap.Config.RGB_565;
                Bitmap b=BitmapFactory.decodeByteArray(source.bytes(),source.offset(),source.length(),opt);
                if(b==null)throw new IOException("取景 JPEG 解码失败");
                session.ui(()->{
                    pendingFrame.set(false);
                    if(disposed || leaving){b.recycle();return;}
                    lastFrame=now;
                    image.update(b);
                    if(!ready){
                        a.diag.mark(LIVE_FRAME);ready=true;
                        state.setText("●  正在取景");updateControls();
                    }
                });
            }
        }catch(Exception e){
            // A command failure closes the view socket too. Let the serialized command
            // finish reporting its result first, especially an unconfirmed shutter.
            session.ui(()->{
                if(!disposed && !leaving)session.worker.execute(()->{
                    if(!disposed && !leaving)session.fail(LIVE_FAIL,e);
                });
            });
        }
    }
    private boolean fresh(){
        return !disposed && !leaving && !background && ready && lastFrame>=0 &&
                SystemClock.elapsedRealtime()-lastFrame<2600;
    }
    private void updateControls(){
        boolean can=fresh() && !busy;
        for(TextView button:commands){button.setEnabled(can);button.setAlpha(can?1f:.4f);}
        image.setEnabled(can);automatic.setEnabled(can && canReceive);
    }
    private void tick(){
        if(disposed || leaving || !started)return;
        if(ready && !fresh()){state.setText("画面暂停，等待相机…");ready=false;updateControls();}
        if(SystemClock.elapsedRealtime()-(lastFrame>=0?lastFrame:opened)>8500){
            a.end("相机没有持续提供取景画面。请重新打开无线通信，检查机身拍摄模式。",true);return;
        }
        if(!busy && !working){
            working=true;
            session.worker.execute(()->{
                try{
                    if(disposed || leaving)return;
                    String label=wifi.statusLive();
                    session.ui(()->{
                        working=false;
                        if(!disposed && !label.isEmpty())values.setText(label);
                    });
                }catch(IOException | RuntimeException e){session.fail(LIVE_FAIL,e);}
            });
        }
        a.handler.postDelayed(tick,1200);
    }
    private interface Command{void run()throws IOException;}
    private void capture(){
        long now=SystemClock.elapsedRealtime();
        if(!fresh() || busy || now-lastShot<850)return;
        lastShot=now;boolean copy=automatic.isChecked() && canReceive;
        perform(SHUTTER,wifi::shutter,"快门指令已确认，请以机身保存结果为准",()->{
            shots++;shutter.setContentDescription("拍照，已发送 "+shots+" 次快门");
            if(copy)leave(true);
        });
    }
    private void perform(Diagnostics.Event event,Command command,String success,Runnable after){
        if(!fresh() || busy)return;
        busy=true;updateControls();note.setText("等待相机响应…");
        session.worker.execute(()->{
            if(!fresh()){
                session.ui(()->{if(!disposed){busy=false;updateControls();note.setText("画面已过期，未发送指令");}});
                return;
            }
            try{
                command.run();a.diag.mark(event);
                session.ui(()->{
                    if(disposed || leaving)return;
                    busy=false;note.setText(success);
                    if(after!=null)after.run();
                    updateControls();
                });
            }catch(FujiWifi.Refused e){
                a.diag.problem(REMOTE_FAIL,e);
                session.ui(()->{
                    if(disposed || leaving)return;
                    busy=false;updateControls();
                    note.setText(e.code==0x2019?"相机正忙，未重试。请先核对机身。":
                            "此操作未被接受，请检查 AF-S、机身档位或拨盘。");
                });
            }catch(IOException | RuntimeException e){
                if(event==SHUTTER){
                    a.diag.problem(REMOTE_FAIL,e);
                    session.ui(()->a.end("快门结果未知。已停止遥控，请先查看相机，避免重复拍摄。",true));
                }else session.fail(REMOTE_FAIL,e);
            }
        });
    }
    void background(){background=true;finish();}
    void finish(){leave(false);}
    private void leave(boolean copy){
        if(disposed || leaving)return;
        leaving=true;done.setEnabled(false);
        a.handler.removeCallbacks(tick);a.handler.removeCallbacks(monitor);
        if(remote){
            updateControls();
            if(stream!=null)stream.stop();
        }else readNow.setEnabled(false);
        state.setText(copy?"正在等待新照片写入存储卡…":"正在返回胶卷…");
        a.diag.mark(remote?LIVE_END:SYNC_OFF);
        session.worker.execute(()->{
            try{
                List<Photo> current;
                if(remote && stream!=null){
                    stream.stop();
                    if(reader!=null)reader.join(1200);
                    if(reader!=null && reader.isAlive())throw new IOException("相机取景通道未退出，已断开，请重新连接");
                    current=wifi.endLive();
                }else current=session.camera.refresh();
                String notice="";
                if(copy && !background){
                    int saved=0;
                    try{
                        for(int i=0;i<4 && !background && !disposed;i++){
                            if(i>0){Thread.sleep(650);current=wifi.refresh();}
                            saved=watch.receive(current);
                            if(saved>0)break;
                        }
                        notice=saved>0?"已把 "+saved+" 张新 JPEG 导入 Pictures/XTLink。":
                                "相机已确认快门指令，尚未读到新 JPEG。请确认机身已保存，再点「工具 → 刷新胶卷」。";
                    }catch(SocketException | EOFException connection){throw connection;}
                    catch(IOException | RuntimeException problem){
                        a.diag.problem(SYNC_FAIL,problem);notice="拍后接收已暂停。"+MainActivity.message(problem);
                    }
                }
                if(!disposed)session.showGallery(current,notice);
            }catch(Exception e){session.fail(remote?LIVE_FAIL:SYNC_FAIL,e);}
        });
    }
    void dispose(){
        disposed=true;
        if(sensitivity!=null)sensitivity.dismiss();
        a.handler.removeCallbacks(tick);a.handler.removeCallbacks(monitor);
        if(stream!=null)stream.stop();
        if(reader!=null)reader.interrupt();
        if(image!=null)image.update(null);
    }
}

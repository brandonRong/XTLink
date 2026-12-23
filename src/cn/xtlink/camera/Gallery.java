package cn.xtlink.camera;

import android.app.*;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.os.*;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.SocketException;
import java.util.*;
import static cn.xtlink.camera.Ui.*;
import static cn.xtlink.camera.Diagnostics.Event.*;

final class Gallery {
    private final MainActivity a;
    private final MainActivity.Session session;
    private final List<Photo> items;
    private final Set<Photo> selected=new LinkedHashSet<>(), saved=new HashSet<>(), noThumb=new HashSet<>(), failed=new HashSet<>();
    private final LruCache<Photo,Bitmap> cache=new LruCache<Photo,Bitmap>((int)Math.min(32*1024*1024,Runtime.getRuntime().maxMemory()/7)){
        @Override protected int sizeOf(Photo p,Bitmap b){return b.getAllocationByteCount();}
    };
    private final Tiles tiles=new Tiles();
    private GridView grid;
    private TextView save,stat,subtitle,toggle,order,back;
    private ProgressBar progress;
    private AlertDialog preview;
    private boolean reading,disposed,requested;
    private volatile boolean stopAfterCurrent;
    private long connected;
    private int thumbErrors;
    private boolean loggedThumbnail;
    private final Runnable pump=()->{requested=false;loadNext();};
    private final Runnable heartbeat=new Runnable(){
        @Override public void run(){
            if(disposed)return;
            if(!reading && !session.transferring && session.camera instanceof FujiWifi){
                session.worker.execute(()->{
                    try{((FujiWifi)session.camera).keepAlive();}
                    catch(IOException e){session.fail(KEEPALIVE_FAIL,e);}
                });
            }
            a.handler.postDelayed(this,5000);
        }
    };
    Gallery(MainActivity a,MainActivity.Session session,List<Photo> files){
        this.a=a;this.session=session;this.items=files;
    }
    void show(){
        a.root.removeAllViews();
        connected=SystemClock.elapsedRealtime()-session.started;
        LinearLayout header=a.row();a.pad(header,8,3);a.add(a.root,header,0);
        header.setBackgroundColor(WHITE);
        back=a.action("断开",0,GREEN,v->exit());header.addView(back);
        a.leading(back,Glyph.Mark.BACK,19,3);a.pad(back,8,5);back.setTextSize(14);
        TextView title=a.text("相机胶卷",19,INK,true);title.setGravity(Gravity.CENTER);a.flex(header,title,0);
        title.setAccessibilityHeading(true);
        order=a.action("反向",0,GREEN,v->{
            if(session.transferring)return;
            Collections.reverse(items);grid.setSelection(0);tiles.notifyDataSetChanged();schedule();
        });header.addView(order);
        a.leading(order,Glyph.Mark.ORDER,19,3);a.pad(order,8,5);order.setTextSize(14);
        order.setContentDescription("反向排列照片");
        LinearLayout line=a.row();a.pad(line,10,3);a.add(a.root,line,0);
        subtitle=a.text("",12,MUTED,false);a.flex(line,subtitle,6);
        toggle=a.action("选本屏",0,GREEN,v->selectVisible());line.addView(toggle);toggle.setTextSize(14);
        grid=new GridView(a);grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(a.dp(5));grid.setVerticalSpacing(a.dp(5));grid.setSelector(new ColorDrawable(0));
        grid.setPadding(a.dp(10),0,a.dp(10),a.dp(10));grid.setClipToPadding(false);
        grid.setVerticalScrollBarEnabled(false);resize();grid.setAdapter(tiles);
        grid.setOnScrollListener(new AbsListView.OnScrollListener(){
            @Override public void onScrollStateChanged(AbsListView v,int state){schedule();}
            @Override public void onScroll(AbsListView v,int first,int count,int total){schedule();}
        });
        grid.setOnItemClickListener((parent,view,pos,id)->{
            if(session.transferring || pos>=items.size())return;
            Photo p=items.get(pos);
            if(failed.remove(p)){schedule();return;}
            if(!ready(p)){a.toast("正在读取照片信息");return;}
            if(saved.contains(p)){a.toast("本次已保存到 Pictures/XTLink");return;}
            if(!selected.remove(p))selected.add(p);
            tiles.notifyDataSetChanged();footer();
        });
        grid.setOnItemLongClickListener((parent,v,pos,id)->{
            if(!session.transferring && pos<items.size())preview(items.get(pos));return true;
        });
        a.root.addView(grid,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout bottom=a.col();bottom.setBackgroundColor(WHITE);a.pad(bottom,18,12);a.add(a.root,bottom,0);
        bottom.setElevation(a.dp(6));
        stat=a.text("",13,MUTED,false);stat.setGravity(Gravity.CENTER);
        stat.setMaxLines(2);stat.setEllipsize(TextUtils.TruncateAt.END);a.add(bottom,stat,0);
        progress=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);bottom.addView(progress,-1,a.dp(12));progress.setVisibility(View.GONE);
        save=a.action("保存至相册",DARK,WHITE,v->{
            if(session.transferring){stopAfterCurrent=true;save.setText("正在完成当前照片…");}
            else saveSelected();
        });save.setMinHeight(a.dp(52));save.setTextSize(16);a.add(bottom,save,9);
        android.graphics.drawable.StateListDrawable saveBackground=new android.graphics.drawable.StateListDrawable();
        saveBackground.addState(new int[]{android.R.attr.state_enabled},a.ripple(DARK,14));
        saveBackground.addState(new int[0],a.shape(PALE,14));save.setBackground(saveBackground);
        save.setTextColor(new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_enabled},{}},new int[]{WHITE,MUTED}));
        footer();schedule();a.handler.postDelayed(heartbeat,5000);
    }
    void resize(){
        Configuration c=a.getResources().getConfiguration();
        grid.setNumColumns(Math.max(3,Math.min(8,c.screenWidthDp/115)));
    }
    void resume(){schedule();}
    void dismiss(){
        disposed=true;
        a.handler.removeCallbacks(heartbeat);a.handler.removeCallbacks(pump);
        if(preview!=null)preview.dismiss();
        cache.evictAll();
    }
    void exit(){
        if(session.transferring){
            new AlertDialog.Builder(a).setTitle("正在传输照片").setMessage("立即断开将取消当前文件，已保存的照片会保留。")
                    .setPositiveButton("断开",(d,i)->a.end("已断开，已保存的照片仍在相册中。",false))
                    .setNegativeButton("继续传输",null).show();
        }else if(!selected.isEmpty()){
            new AlertDialog.Builder(a).setTitle("放弃所选照片？").setMessage("断开后需要重新选择，存储卡中的照片不受影响。")
                    .setPositiveButton("断开",(d,i)->a.end("已断开连接",false)).setNegativeButton("返回",null).show();
        }else a.end(saved.isEmpty()?"已断开连接":"已断开，已保存 "+saved.size()+" 张照片。",false);
    }
    private boolean ready(Photo p){return !p.name.isEmpty() && Album.image(p.name) && !failed.contains(p);}
    private void selectVisible(){
        if(session.transferring)return;
        if(!selected.isEmpty()){selected.clear();}
        else{
            int last=Math.min(grid.getLastVisiblePosition(),items.size()-1);
            for(int i=Math.max(0,grid.getFirstVisiblePosition());i<=last;i++){
                Photo p=items.get(i);
                if(ready(p) && !saved.contains(p))selected.add(p);
            }
            if(selected.isEmpty())a.toast("未找到可选的照片，请稍候");
        }
        tiles.notifyDataSetChanged();footer();
    }
    private void footer(){
        if(session.transferring)return;
        subtitle.setText(String.format(Locale.CHINA,"%s  ·  目录 %.1f 秒  ·  已存 %d 张",session.mode,connected/1000d,saved.size()));
        toggle.setText(selected.isEmpty()?"选本屏":"清空");
        progress.setVisibility(View.GONE);
        save.setEnabled(!selected.isEmpty());
        save.setText(selected.isEmpty()?"选择照片后保存":"保存 "+selected.size()+" 张到相册");
        if(items.isEmpty())stat.setText("这个目录没有 JPEG 或 RAF 照片");
        else if(!failed.isEmpty())stat.setText("部分文件读取失败，点对应位置重试");
        else if(thumbErrors>0)stat.setText("部分照片无缩略图，可按文件名选取");
        else stat.setText(selected.isEmpty()?"点按选择，长按查看缩略图":"保持应用在前台，文件保存至 Pictures/XTLink");
    }
    private void preview(Photo p){
        if(!ready(p))return;
        Bitmap bmp=cache.get(p);
        String detail=(p.time>0?new java.text.SimpleDateFormat("yyyy-MM-dd  HH:mm",Locale.CHINA).format(new Date(p.time))+"    ":"")
                +(p.size>0?String.format(Locale.CHINA,"%.1f MB",p.size/1048576d):"");
        AlertDialog.Builder b=new AlertDialog.Builder(a).setTitle(p.name).setNegativeButton("关闭",null);
        LinearLayout box=a.col();a.pad(box,20,10);
        if(bmp!=null){
            ImageView view=new ImageView(a);view.setImageBitmap(bmp);view.setScaleType(ImageView.ScaleType.FIT_CENTER);
            box.addView(view,-1,a.dp(Math.min(310,a.getResources().getConfiguration().screenHeightDp/2)));
        }else a.add(box,a.text("相机没有提供缩略图",14,MUTED,false),0);
        if(!detail.isEmpty())a.add(box,a.text(detail,13,MUTED,false),8);
        b.setView(box);
        if(!saved.contains(p))b.setPositiveButton(selected.contains(p)?"取消选择":"选中",(d,i)->{
            if(!selected.remove(p))selected.add(p);tiles.notifyDataSetChanged();footer();
        });
        preview=b.show();
    }

    private void schedule(){
        if(!disposed && !requested && !reading && !session.transferring){
            requested=true;a.handler.post(pump);
        }
    }
    private void loadNext(){
        if(reading || session.transferring || disposed || grid.getChildCount()==0)return;
        int last=Math.min(items.size()-1,grid.getLastVisiblePosition());
        for(int i=Math.max(0,grid.getFirstVisiblePosition());i<=last;i++){
            Photo p=items.get(i);
            if(failed.contains(p) || noThumb.contains(p) || cache.get(p)!=null)continue;
            reading=true;session.worker.execute(()->readTile(p));return;
        }
    }
    private void readTile(Photo p){
        Bitmap bitmap=null;boolean bad=false;
        try{
            if(p.name.isEmpty())session.camera.inspect(p);
            if(Album.image(p.name)){
                byte[] data=session.camera.thumbnail(p);
                if(data!=null && data.length>0){
                    BitmapFactory.Options opts=new BitmapFactory.Options();
                    opts.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(data,0,data.length,opts);
                    opts.inJustDecodeBounds=false;opts.inSampleSize=1;
                    while(Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>480)opts.inSampleSize*=2;
                    opts.inPreferredConfig=Bitmap.Config.RGB_565;
                    bitmap=BitmapFactory.decodeByteArray(data,0,data.length,opts);
                }
            }
        }catch(SocketException|EOFException ex){session.fail(THUMB_FAIL,ex);return;}
        catch(IOException|RuntimeException ex){
            if(!loggedThumbnail){a.diag.problem(THUMB_FAIL,ex);loggedThumbnail=true;}
            bad=p.name.isEmpty();
        }
        final boolean error=bad;
        final Bitmap result=bitmap;
        session.ui(()->{
            reading=false;
            if(error)failed.add(p);
            else if(!Album.image(p.name))items.remove(p);
            else if(result!=null)cache.put(p,result);
            else {noThumb.add(p);thumbErrors++;}
            tiles.notifyDataSetChanged();
            if(error || items.isEmpty() || noThumb.contains(p))footer();
            schedule();
        });
    }
    private final class Cell extends FrameLayout {
        final ImageView image;
        final TextView check,caption;
        final android.graphics.drawable.GradientDrawable selection=a.shape(0,10);
        Cell(){
            super(a);setClipToOutline(true);setBackground(a.shape(PALE,10));
            selection.setStroke(a.dp(2.5f),LIME);
            ImageView placeholder=new ImageView(a);placeholder.setImageDrawable(new Glyph(Glyph.Mark.CAMERA,a.dp(28),0x77596963));
            addView(placeholder,new FrameLayout.LayoutParams(a.dp(28),a.dp(28),Gravity.CENTER));
            image=new ImageView(a);image.setScaleType(ImageView.ScaleType.CENTER_CROP);addView(image,-1,-1);
            caption=a.text("",11,WHITE,true);caption.setSingleLine();caption.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            caption.setGravity(Gravity.CENTER);
            android.graphics.drawable.GradientDrawable fade=new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x00101b19,0xa5101b19,0xe0101b19});
            int radius=a.dp(10);
            fade.setCornerRadii(new float[]{0,0,0,0,radius,radius,radius,radius});caption.setBackground(fade);
            caption.setPadding(a.dp(4),a.dp(15),a.dp(4),a.dp(6));
            addView(caption,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
            check=a.text("",13,INK,true);check.setGravity(Gravity.CENTER);
            check.setMinHeight(a.dp(24));check.setMinWidth(a.dp(24));a.pad(check,4,2);
            FrameLayout.LayoutParams param=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.END);
            param.topMargin=a.dp(6);param.rightMargin=a.dp(6);addView(check,param);
        }
        @Override protected void onMeasure(int w,int h){super.onMeasure(w,MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w),MeasureSpec.EXACTLY));}
        void bind(Photo p){
            Bitmap bitmap=cache.get(p);image.setImageBitmap(bitmap);
            boolean chosen=selected.contains(p),done=saved.contains(p);
            setForeground(chosen?selection:null);
            String name=failed.contains(p)?"点按重试":p.name.isEmpty()?"读取中…":p.name;
            caption.setText(name);
            check.setText(done?"已存":chosen?"✓":"");check.setTextSize(done?10:15);
            check.setTextColor(done?WHITE:INK);
            android.graphics.drawable.GradientDrawable bg=a.shape(done?GREEN:chosen?LIME:0x5012241d,15);
            bg.setStroke(a.dp(1.5f),chosen?LIME:WHITE);check.setBackground(bg);
            check.setVisibility(ready(p)?View.VISIBLE:View.INVISIBLE);
            setContentDescription(name+(done?" 已保存":chosen?" 已选中":""));
        }
    }
    private final class Tiles extends BaseAdapter {
        @Override public int getCount(){return items.size();}
        @Override public Photo getItem(int pos){return items.get(pos);}
        @Override public long getItemId(int pos){return items.get(pos).id;}
        @Override public View getView(int pos,View old,ViewGroup parent){
            Cell cell=old==null?new Cell():(Cell)old;cell.bind(items.get(pos));return cell;
        }
    }

    private void saveSelected(){
        if(selected.isEmpty())return;
        List<Photo> list=new ArrayList<>(selected);
        session.transferring=true;stopAfterCurrent=false;save.setText("完成当前照片后停止");
        progress.setVisibility(View.VISIBLE);progress.setProgress(0);
        order.setEnabled(false);toggle.setEnabled(false);
        stat.setText("准备传输 "+list.size()+" 张照片…");
        a.diag.mark(SAVE);
        session.worker.execute(()->transfer(list));
    }
    private void transfer(List<Photo> list){
        long start=SystemClock.elapsedRealtime(),total=0;
        int completed=0;String error=null;
        for(Photo p:list){
            if(session.stopped || stopAfterCurrent)break;
            final int index=completed;
            final long before=total;
            final long[] last={0,0};
            session.ui(()->stat.setText((index+1)+" / "+list.size()+"    "+p.name));
            try{
                Album.save(a.getContentResolver(),session.camera,p,count->{
                    if(session.stopped || Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                    long now=SystemClock.elapsedRealtime();last[1]=count;
                    if(now-last[0]<100)return;
                    last[0]=now;
                    double partial=p.size>0?Math.min(1,(double)count/p.size):0;
                    String info=String.format(Locale.CHINA,"%d / %d    %.1f MB    %.1f MB/s",index+1,list.size(),
                            count/1048576d,(before+count)*1000d/(1048576d*Math.max(1,now-start)));
                    session.ui(()->{stat.setText(info);progress.setProgress((int)(1000*(index+partial)/list.size()));});
                });
                ++completed;total+=last[1];
                session.ui(()->{selected.remove(p);saved.add(p);tiles.notifyDataSetChanged();});
            }catch(SocketException|EOFException e){
                String msg="本次已存 "+completed+" 张。"+MainActivity.message(e);
                session.ui(()->{a.diag.problem(SAVE_FAIL,e);a.end(msg,true);});return;
            }catch(IOException|RuntimeException e){
                if(!session.stopped)a.diag.problem(SAVE_FAIL,e);
                error=p.name+" · "+MainActivity.message(e);break;
            }
        }
        final String report="本次已存 "+completed+" 张  ·  "+String.format(Locale.CHINA,"%.1f MB",total/1048576d);
        final String failure=error;
        session.ui(()->{
            if(failure==null)a.diag.mark(stopAfterCurrent?SAVE_STOP:SAVE_OK);
            session.transferring=false;a.scheduleIdleDisconnect();toggle.setEnabled(true);order.setEnabled(true);
            footer();stat.setText(report);schedule();
            if(failure!=null)new AlertDialog.Builder(a).setTitle("传输暂停")
                    .setMessage(report+"\n"+failure+"\n未完成的照片已保留选中。")
                    .setPositiveButton("知道了",null).show();
            else a.toast(report+"  ·  Pictures/XTLink");
        });
    }
}

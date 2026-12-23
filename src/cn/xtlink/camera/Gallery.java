package cn.xtlink.camera;

import android.app.*;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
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

final class Gallery implements Transfer.Listener,RangeGrid.Listener {
    private final MainActivity a;
    private final MainActivity.Session session;
    private final PhotoCatalog catalog;
    private final ThumbnailCache disk;
    private final List<Photo> items;
    private final Set<Photo> selected=new LinkedHashSet<>(),noThumb=new HashSet<>();
    private final LruCache<Photo,Bitmap> cache=new LruCache<Photo,Bitmap>((int)Math.min(32*1024*1024,Runtime.getRuntime().maxMemory()/7)){
        @Override protected int sizeOf(Photo p,Bitmap b){return b.getAllocationByteCount();}
    };
    private final Tiles tiles=new Tiles();
    private LinearLayout page,menu,banners,bottom;
    private RangeGrid grid;
    private TextView save,stat,subtitle,visible,clear,order,home,filterButton,fresh,columns,review,pending,reset;
    private ProgressBar progress;
    private AlertDialog dialog;
    private FilterDialog filters;
    private PhotoCatalog.Filter filter=new PhotoCatalog.Filter();
    private boolean reading,disposed,requested,parked,reverse,chosenOnly,scanning,loading;
    private volatile boolean cancelScan;
    private int density,imported,parkedTop,parkedFirst;
    private boolean loggedThumbnail,loggedCache;
    private Set<Photo> baseline;
    private boolean adding;
    private int rangeFirst,rangeLast;
    private Transfer task;
    private final Runnable pump=()->{requested=false;loadNext();};
    private final Runnable heartbeat=new Runnable(){
        @Override public void run(){
            if(disposed)return;
            if(!reading && !busy() && session.camera instanceof FujiWifi){
                session.worker.execute(()->{
                    try{((FujiWifi)session.camera).keepAlive();}
                    catch(IOException e){session.fail(KEEPALIVE_FAIL,e);}
                });
            }
            a.handler.postDelayed(this,5000);
        }
    };
    Gallery(MainActivity a,MainActivity.Session s,PhotoCatalog catalog,ThumbnailCache disk){
        this.a=a;session=s;this.catalog=catalog;this.disk=disk;
        items=new ArrayList<>(catalog.all);
        density=a.getSharedPreferences("gallery",Context.MODE_PRIVATE).getInt("columns",0);
    }
    private TextView button(String label,View.OnClickListener click){
        TextView t=a.action(label,0,GREEN,click);a.pad(t,5,4);
        t.setTextSize(a.getResources().getConfiguration().fontScale>1.18f?12:14);
        t.setSingleLine();t.setMinHeight(a.dp(48));return t;
    }
    void show(){
        a.root.removeAllViews();
        page=a.col();a.root.addView(page,-1,-1);
        LinearLayout header=a.row();a.pad(header,10,2);a.add(page,header,0);
        header.setBackgroundColor(WHITE);
        home=button("首页",v->back());a.leading(home,Glyph.Mark.BACK,19,2);header.addView(home);
        home.setContentDescription("返回首页，保留连接一分钟");
        TextView title=a.text("相机胶卷",19,INK,true);title.setGravity(Gravity.CENTER);a.flex(header,title,0);
        title.setAccessibilityHeading(true);title.setSingleLine();title.setEllipsize(TextUtils.TruncateAt.END);
        TextView exit=button("断开",v->exit());exit.setTextColor(ALERT);exit.setMinWidth(a.dp(61));header.addView(exit);
        menu=a.col();a.add(page,menu,0);
        LinearLayout line=a.row();a.pad(line,12,0);a.add(menu,line,0);
        subtitle=a.text("",12,MUTED,false);subtitle.setMaxLines(2);a.flex(line,subtitle,3);
        order=button("反向",v->{
            if(busy())return;
            reverse=!reverse;Collections.reverse(items);resetPosition();
        });line.addView(order);order.setContentDescription("反向排列照片");
        a.leading(order,Glyph.Mark.ORDER,17,3);
        columns=button("",v->cycle());line.addView(columns);
        LinearLayout tools=a.row();a.pad(tools,10,0);a.add(menu,tools,0);
        filterButton=button("筛选",v->scan(Action.FILTER));
        fresh=button("选未存",v->scan(Action.NEW));
        visible=button("选本屏",v->selectVisible());
        clear=button("清空",v->{if(!busy()){selected.clear();selectionChanged();}});
        clear.setContentDescription("清空已选照片");
        for(TextView t:new TextView[]{filterButton,fresh,visible,clear}){
            t.setBackground(a.ripple(WHITE,12));a.flex(tools,t,t==filterButton?0:5);
        }
        pending=button("",v->scan(Action.RESUME));pending.setBackground(a.ripple(LIME,12));
        reset=button("",v->{
            if(busy())return;
            if(chosenOnly)chosenOnly=false;else filter=new PhotoCatalog.Filter();
            rebuild();
        });reset.setBackground(a.ripple(PALE,12));
        banners=a.col();a.add(page,banners,0);
        for(TextView t:new TextView[]{pending,reset}){
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
            lp.leftMargin=lp.rightMargin=a.dp(10);lp.bottomMargin=a.dp(7);banners.addView(t,lp);
        }
        grid=new RangeGrid(a,this);grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(a.dp(4));grid.setVerticalSpacing(a.dp(4));grid.setSelector(new ColorDrawable(0));
        grid.setPadding(a.dp(10),0,a.dp(10),a.dp(10));grid.setClipToPadding(false);
        grid.setVerticalScrollBarEnabled(false);grid.setAdapter(tiles);
        grid.setOnScrollListener(new AbsListView.OnScrollListener(){
            @Override public void onScrollStateChanged(AbsListView v,int state){schedule();}
            @Override public void onScroll(AbsListView v,int first,int count,int total){schedule();}
        });
        grid.setOnItemClickListener((parent,view,pos,id)->{
            if(busy() || pos>=items.size())return;
            Photo p=items.get(pos);
            if(catalog.failed.remove(p)){schedule();return;}
            if(!ready(p)){a.toast("正在核对照片信息");return;}
            if(catalog.saved.containsKey(p)){a.toast("这张已保存，长按可预览");return;}
            if(!selected.remove(p))selected.add(p);
            selectionChanged();
        });
        grid.setOnItemLongClickListener((parent,v,pos,id)->{
            if(!busy() && pos<items.size())preview(items.get(pos));return true;
        });
        page.addView(grid,new LinearLayout.LayoutParams(-1,0,1));
        bottom=a.col();bottom.setBackgroundColor(WHITE);a.add(page,bottom,0);
        bottom.setElevation(a.dp(6));bottom.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout status=a.col();a.add(bottom,status,0);
        stat=a.text("",13,MUTED,false);stat.setGravity(Gravity.CENTER);
        stat.setMaxLines(2);stat.setEllipsize(TextUtils.TruncateAt.END);a.add(status,stat,0);
        progress=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);status.addView(progress,-1,a.dp(12));progress.setVisibility(View.GONE);
        LinearLayout actions=a.row();a.add(bottom,actions,8);
        review=button("已选",v->{if(!busy()){chosenOnly=!chosenOnly;rebuild();}});
        review.setBackground(a.ripple(PALE,14));review.setMinHeight(a.dp(52));
        review.setMinWidth(a.dp(64));actions.addView(review);
        save=a.action("",DARK,WHITE,v->{
            if(scanning){stopScan();return;}
            if(session.transferring){task.stop=true;save.setText("正在完成当前照片…");return;}
            if(!loading)saveSelected();
        });
        save.setMinHeight(a.dp(52));save.setTextSize(16);a.flex(actions,save,0);
        android.graphics.drawable.StateListDrawable background=new android.graphics.drawable.StateListDrawable();
        background.addState(new int[]{android.R.attr.state_enabled},a.ripple(DARK,14));
        background.addState(new int[0],a.shape(PALE,14));save.setBackground(background);
        save.setTextColor(new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_enabled},{}},new int[]{WHITE,MUTED}));
        resize();footer();schedule();a.handler.postDelayed(heartbeat,5000);
    }
    void resize(){
        Configuration c=a.getResources().getConfiguration();
        boolean wide=c.screenWidthDp>=600 && c.screenHeightDp<540;
        // Keep at least a row of photos usable when both filter and transfer banners are visible.
        for(LinearLayout bar:new LinearLayout[]{menu,banners,bottom}){
            bar.setOrientation(wide?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
            for(int i=0;i<bar.getChildCount();i++){
                View child=bar.getChildAt(i);
                LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)child.getLayoutParams();
                lp.width=wide?0:-1;lp.weight=wide?1:0;
                if(bar==bottom && i==1)lp.topMargin=wide?0:a.dp(8);
                child.setLayoutParams(lp);
            }
        }
        menu.setPadding(0,wide?a.dp(3):0,0,a.dp(wide?4:8));
        a.pad(bottom,14,wide?4:10);
        int n=density==0?Math.max(3,Math.min(7,c.screenWidthDp/115)):density;
        if(c.screenWidthDp<380)n=Math.min(5,n);
        grid.setNumColumns(n);columns.setText(n+" 列");
        columns.setContentDescription("当前 "+n+" 列，点按切换密度");
    }
    private void cycle(){
        if(busy())return;
        int n=grid.getNumColumns(),first=grid.getFirstVisiblePosition();
        density=n<=3?5:n<=5 && a.getResources().getConfiguration().screenWidthDp>=380?7:3;
        a.getSharedPreferences("gallery",Context.MODE_PRIVATE).edit().putInt("columns",density).apply();
        resize();tiles.notifyDataSetChanged();grid.setSelection(Math.max(0,first));schedule();
    }
    private boolean busy(){return scanning || session.transferring || loading;}
    void resume(){schedule();}
    void dismiss(){
        disposed=true;cancelScan=true;
        a.handler.removeCallbacks(heartbeat);a.handler.removeCallbacks(pump);
        if(dialog!=null)dialog.dismiss();
        if(filters!=null)filters.close();
        cache.evictAll();
    }
    void back(){
        if(scanning){stopScan();return;}
        if(session.transferring){exit();return;}
        if(parked || disposed)return;
        parked=true;parkedFirst=Math.max(0,grid.getFirstVisiblePosition());
        parkedTop=grid.getChildCount()==0?0:grid.getChildAt(0).getTop();
        a.park();
    }
    void reattach(){
        if(dialog!=null)dialog.dismiss();
        a.root.removeAllViews();a.root.addView(page,-1,-1);parked=false;
        grid.setSelectionFromTop(parkedFirst,parkedTop);footer();schedule();
    }
    void exit(){
        if(session.transferring || loading){
            dialog=new AlertDialog.Builder(a).setTitle("正在读取照片").setMessage("立即断开会取消当前文件。已保存的照片会保留。")
                    .setPositiveButton("断开",(d,i)->a.end("已断开，重连后可查看待续传任务。",false))
                    .setNegativeButton("继续",null).show();
        }else if(!selected.isEmpty()){
            dialog=new AlertDialog.Builder(a).setTitle("断开连接？")
                    .setMessage("未开始保存的选图会清空。待续传任务和已保存的照片会保留。")
                    .setPositiveButton("断开",(d,i)->a.end("已断开连接",false)).setNegativeButton("返回",null).show();
        }else a.end(imported==0?"已断开连接":"已断开，已保存 "+imported+" 张照片。",false);
    }

    private boolean ready(Photo p){return catalog.ready.contains(p);}
    private boolean selectable(Photo p){return ready(p) && !catalog.saved.containsKey(p);}
    private void selectVisible(){
        if(busy())return;
        int first=Math.max(0,grid.getFirstVisiblePosition());
        int last=Math.min(grid.getLastVisiblePosition(),items.size()-1);
        if(last<first)return;
        // Capture the visible range before the user scrolls or the pending banner changes height.
        List<Photo> screen=new ArrayList<>(items.subList(first,last+1));
        withMetadata(screen,()->{
            int before=selected.size();
            for(Photo p:screen)if(selectable(p))selected.add(p);
            if(before==selected.size())a.toast("本屏没有更多可选照片");
            selectionChanged();
        });
    }
    @Override public boolean start(int position){
        if(busy() || chosenOnly || position>=items.size() || catalog.saved.containsKey(items.get(position)))return false;
        baseline=new LinkedHashSet<>(selected);adding=!baseline.contains(items.get(position));
        rangeFirst=rangeLast=position;
        return true;
    }
    @Override public void range(int from,int to){
        if(baseline==null)return;
        selected.clear();selected.addAll(baseline);
        rangeFirst=Math.min(from,to);rangeLast=Math.min(Math.max(from,to),items.size()-1);
        for(int i=rangeFirst;i<=rangeLast;i++){
            Photo p=items.get(i);
            if(selectable(p)){if(adding)selected.add(p);else selected.remove(p);}
        }
        repaint();footer();
    }
    @Override public void finish(boolean cancelled){
        if(baseline==null || disposed)return;
        if(cancelled){selected.clear();selected.addAll(baseline);}
        baseline=null;
        if(!cancelled && adding && rangeFirst<=rangeLast && rangeLast<items.size()){
            List<Photo> range=new ArrayList<>(items.subList(rangeFirst,rangeLast+1));
            withMetadata(range,()->{
                for(Photo p:range)if(selectable(p))selected.add(p);
                selectionChanged();
            });
        }else selectionChanged();
        schedule();
    }
    private void repaint(){repaint(null);}
    private void repaint(Photo changed){
        int first=grid.getFirstVisiblePosition();
        for(int i=0;i<grid.getChildCount();i++){
            int pos=first+i;
            if(pos<0 || pos>=items.size())continue;
            Photo p=items.get(pos);
            if(changed==null || changed==p)((Cell)grid.getChildAt(i)).bind(p);
        }
    }
    private void selectionChanged(){
        if(chosenOnly)rebuild();else{repaint();footer();}
    }
    private void resetPosition(){tiles.notifyDataSetChanged();grid.setSelection(0);schedule();}
    private void rebuild(){
        if(selected.isEmpty())chosenOnly=false;
        items.clear();
        if(chosenOnly)items.addAll(selected);
        else for(Photo p:catalog.all)if(catalog.fits(p,filter))items.add(p);
        if(reverse)Collections.reverse(items);
        resetPosition();footer();
    }
    private void controls(boolean enabled){
        for(TextView v:new TextView[]{order,columns,filterButton,fresh,visible,clear,review,pending,reset}){
            v.setEnabled(enabled);v.setAlpha(enabled?1f:.5f);
        }
        home.setEnabled(enabled);home.setAlpha(enabled?1:.5f);
        if(!enabled)review.setVisibility(View.GONE);
    }
    private void footer(){
        if(busy())return;
        String scope=filter.active() || chosenOnly?"当前 "+items.size()+" 张":items.size()+" 张  ·  已存 "+catalog.saved.size()+" 张";
        subtitle.setText(session.mode+"  ·  "+scope);
        boolean any=!selected.isEmpty();
        clear.setEnabled(any);clear.setAlpha(any?1:.45f);
        fresh.setEnabled(!chosenOnly);fresh.setAlpha(chosenOnly?.45f:1);
        pending.setVisibility(catalog.pending.isEmpty()?View.GONE:View.VISIBLE);
        pending.setText("待续传 "+catalog.pending.size()+" 张    ·    核对并续传");
        reset.setVisibility(chosenOnly || filter.active()?View.VISIBLE:View.GONE);
        reset.setText(chosenOnly?"正在查看已选照片   ·   返回列表":filter.label()+"    ×");
        filterButton.setBackground(a.ripple(filter.active()?DARK:WHITE,12));
        filterButton.setTextColor(filter.active()?WHITE:GREEN);
        review.setVisibility(any?View.VISIBLE:View.GONE);review.setText(chosenOnly?"返回":"已选");
        ((LinearLayout.LayoutParams)save.getLayoutParams()).leftMargin=any?a.dp(8):0;
        progress.setVisibility(View.GONE);save.setEnabled(any);
        save.setText(any?"保存 "+selected.size()+" 张到相册":"选择照片后保存");
        if(items.isEmpty())stat.setText(filter.active()?"没有符合条件的照片，点上方筛选条重置":"这个目录没有 JPEG 或 RAF 照片");
        else if(!catalog.failed.isEmpty())stat.setText("部分文件读取失败，可清除筛选后点对应位置重试");
        else if(!any && !noThumb.isEmpty())stat.setText("部分照片无缩略图，可按文件名选择");
        else if(any && filter.active() && !chosenOnly)stat.setText("保留跨筛选选图，点「已选」核对全部照片");
        else stat.setText(any?"保存至 Pictures/XTLink  ·  传输时请保持前台":"点按或横滑选图，长按查看大图");
    }

    private enum Action{FILTER,NEW,RESUME}
    private void stopScan(){cancelScan=true;save.setText("完成当前读取后取消…");}
    private void scan(Action action){withMetadata(catalog.all,()->afterScan(action));}
    private void withMetadata(List<Photo> scope,Runnable done){
        if(busy() || disposed)return;
        boolean whole=scope==catalog.all;
        if(catalog.complete() || (!whole && catalog.ready.containsAll(scope))){done.run();return;}
        scanning=true;cancelScan=false;controls(false);
        save.setEnabled(true);save.setText("取消读取");
        progress.setVisibility(View.VISIBLE);progress.setProgress(0);
        String label=whole?"正在核对目录":"正在核对选图";
        stat.setText(label+"，只读取照片信息…");
        a.diag.mark(CATALOG);
        session.worker.execute(()->{
            long[] last={0};
            try{
                boolean complete=catalog.scan(scope,(count,total)->{
                    if(cancelScan || session.stopped)return false;
                    long now=SystemClock.elapsedRealtime();
                    if(now-last[0]>=120){
                        last[0]=now;session.ui(()->progress(label+"   "+count+" / "+total,1000*count/total));
                    }
                    return true;
                },a.diag);
                Set<String> remaining=catalog.store.pending(catalog.source);
                session.ui(()->{
                    scanning=false;controls(true);
                    catalog.pending.clear();catalog.pending.addAll(remaining);
                    items.removeAll(catalog.unsupported);
                    tiles.notifyDataSetChanged();footer();schedule();
                    if(complete && !cancelScan)done.run();
                    else{a.diag.mark(CATALOG_STOP);stat.setText("已停止读取，保留已核对的照片信息");}
                });
            }catch(IOException | RuntimeException e){session.fail(CATALOG_FAIL,e);}
        });
    }
    private void afterScan(Action action){
        if(action==Action.FILTER){
            filters=new FilterDialog(a,catalog,filter,f->{filter=f;chosenOnly=false;rebuild();});
            filters.show();return;
        }
        if(action==Action.RESUME){
            List<Photo> match=catalog.resumeList();
            int missing=catalog.pending.size()-match.size();
            if(match.isEmpty()){
                dialog=new AlertDialog.Builder(a).setTitle("没有可恢复的照片")
                        .setMessage(catalog.pending.isEmpty()?"这些照片已在手机相册中。":"请检查是否使用了相同的存储卡和连接方式。无法唯一匹配的照片不会自动选中。")
                        .setPositiveButton("知道了",null).show();return;
            }
            String msg="已匹配 "+match.size()+" 张，已保存的照片会跳过。中断的单张会重新传输。";
            if(missing>0)msg+="\n另有 "+missing+" 张无法确认，已保留待续传记录。";
            if(!selected.isEmpty())msg+="\n继续将用这批照片替换当前选图。";
            dialog=new AlertDialog.Builder(a).setTitle("恢复上次传输").setMessage(msg)
                    .setPositiveButton("继续保存",(d,i)->restore(match,true))
                    .setNeutralButton("先看照片",(d,i)->restore(match,false)).setNegativeButton("取消",null).show();
            return;
        }
        int before=selected.size(),uncertain=0;
        for(Photo p:items){
            if(selectable(p) && !catalog.uncertain(p))selected.add(p);
            else if(selectable(p) && !selected.contains(p))uncertain++;
        }
        selectionChanged();
        String report="新选 "+(selected.size()-before)+" 张  ·  已跳过已保存照片";
        if(uncertain>0)report+="\n"+uncertain+" 张信息不足，请手动选择";
        if(!catalog.failed.isEmpty())report+="  ·  "+catalog.failed.size()+" 张未读到";
        stat.setText(report);
    }
    private void restore(List<Photo> photos,boolean transfer){
        selected.clear();selected.addAll(photos);chosenOnly=true;rebuild();
        a.diag.mark(RESUME);
        if(transfer)saveSelected();
    }

    private void preview(Photo p){
        if(!ready(p)){a.toast("正在读取照片信息");return;}
        Bitmap bmp=cache.get(p);
        if(bmp==null)for(int i=0;i<grid.getChildCount();i++){
            Cell cell=(Cell)grid.getChildAt(i);
            if(cell.bound==p){bmp=cell.shown;break;}
        }
        Uri local=catalog.saved.get(p);
        String detail=(p.time>0?new java.text.SimpleDateFormat("yyyy-MM-dd  HH:mm",Locale.CHINA).format(new Date(p.time))+"    ":"")
                +(p.size>0?String.format(Locale.CHINA,"%.1f MB",p.size/1048576d):"");
        AlertDialog.Builder b=new AlertDialog.Builder(a).setTitle(p.name).setNegativeButton("关闭",null);
        LinearLayout box=a.col();a.pad(box,16,7);
        PhotoPreview.Zoom view=new PhotoPreview.Zoom(a);
        int height=Math.min(360,Math.max(112,a.getResources().getConfiguration().screenHeightDp/2-38));
        box.addView(view,-1,a.dp(height));view.show(bmp);
        String source=bmp==null?"相机没有提供缩略图":"缩略图";
        if(p.width>0 && p.height>0)source+="  ·  目录 "+p.width+" × "+p.height;
        TextView description=a.text(source,13,MUTED,false);a.add(box,description,9);
        if(!detail.isEmpty())a.add(box,a.text(detail,13,MUTED,false),5);
        b.setView(box);
        if(local==null)b.setPositiveButton(selected.contains(p)?"取消选择":"选中",(d,i)->{
            if(!selected.remove(p))selected.add(p);selectionChanged();
        });
        boolean jpeg=!Album.raw(p.name);
        if(jpeg)b.setNeutralButton("看大图",null);
        AlertDialog popup=b.show();dialog=popup;
        popup.setOnDismissListener(d->{view.show(null);if(dialog==popup)dialog=null;});
        if(jpeg)popup.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{
            if(busy() || disposed)return;
            loading=true;controls(false);a.diag.mark(PREVIEW);
            v.setEnabled(false);save.setEnabled(false);stat.setText("正在读取大图…");
            description.setText(local==null?"正在读取 JPEG，完成后可直接保存…":"正在读取手机相册…");
            session.worker.execute(()->{
                long[] last={0};
                try{
                    PhotoPreview.Detail result=session.preview.load(a.getContentResolver(),session.camera,p,local,bytes->{
                        if(session.stopped || Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                        long now=SystemClock.elapsedRealtime();
                        if(now-last[0]>=150){
                            last[0]=now;
                            String info=String.format(Locale.CHINA,"正在读取大图  ·  %.1f MB",bytes/1048576d);
                            session.ui(()->{if(popup.isShowing())description.setText(info);stat.setText(info);});
                        }
                    });
                    session.ui(()->{
                        if(popup.isShowing()){
                            view.show(result.image);
                            description.setText(result.caption+"\n双击或双指缩放，放大后拖动");
                            if(local!=null)v.setVisibility(View.GONE);
                            else {
                                Button direct=popup.getButton(AlertDialog.BUTTON_NEUTRAL);
                                direct.setText("保存这张");direct.setEnabled(true);
                                direct.setOnClickListener(action->{
                                    if(busy() || disposed || !selectable(p))return;
                                    popup.dismiss();
                                    selected.add(p);
                                    saveFiles(Collections.singletonList(p));
                                });
                            }
                        }
                        previewDone();
                    });
                }catch(SocketException | EOFException e){session.fail(PREVIEW_FAIL,e);}
                catch(IOException | RuntimeException e){
                    a.diag.problem(PREVIEW_FAIL,e);
                    session.ui(()->{
                        v.setEnabled(true);description.setText("大图读取失败，仍可尝试保存原文件");
                        previewDone();
                    });
                }
            });
        });
    }
    private void previewDone(){loading=false;controls(true);footer();schedule();}

    private void schedule(){
        if(!disposed && !parked && !requested && !reading && !busy()){
            requested=true;a.handler.post(pump);
        }
    }
    private void loadNext(){
        if(reading || busy() || parked || disposed || grid.getChildCount()==0)return;
        int last=Math.min(items.size()-1,grid.getLastVisiblePosition());
        for(int i=Math.max(0,grid.getFirstVisiblePosition());i<=last;i++){
            Photo p=items.get(i);
            if(catalog.failed.contains(p) || noThumb.contains(p) || cache.get(p)!=null)continue;
            Cell cell=(Cell)grid.getChildAt(i-grid.getFirstVisiblePosition());
            // Do not re-fetch a visible image just evicted by the memory budget of a dense grid.
            if(cell!=null && cell.bound==p && cell.shown!=null)continue;
            reading=true;session.worker.execute(()->readTile(p));return;
        }
    }
    private void readTile(Photo p){
        Bitmap bitmap=null;
        try{
            if(catalog.inspect(p)){
                bitmap=disk.load(p.key);
                if(bitmap==null){
                    bitmap=ThumbnailCache.decode(session.camera.thumbnail(p));
                    if(bitmap!=null)disk.put(p.key,bitmap);
                }else if(!loggedCache){
                    a.diag.mark(CACHE_HIT);loggedCache=true;
                }
            }
        }catch(SocketException | EOFException ex){session.fail(THUMB_FAIL,ex);return;}
        catch(IOException | RuntimeException ex){
            if(!loggedThumbnail){a.diag.problem(THUMB_FAIL,ex);loggedThumbnail=true;}
            if(!ready(p))catalog.failed.add(p);
        }
        final Bitmap result=bitmap;
        session.ui(()->{
            reading=false;
            if(catalog.unsupported.contains(p)){
                if(grid.dragging())grid.endDrag(true);
                items.remove(p);tiles.notifyDataSetChanged();
            }else if(ready(p)){
                if(result!=null)cache.put(p,result);
                else noThumb.add(p);
                if(catalog.saved.containsKey(p))catalog.pending.remove(p.key);
            }
            repaint(catalog.uncertain(p)?null:p);
            if(catalog.failed.contains(p) || noThumb.contains(p) ||
                    catalog.saved.containsKey(p) || catalog.unsupported.contains(p))footer();
            schedule();
        });
    }
    private final class Cell extends FrameLayout {
        final ImageView image;
        final TextView check,caption;
        Photo bound;
        Bitmap shown;
        private final Path rounded=new Path();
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
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            super.onSizeChanged(w,h,oldW,oldH);
            rounded.rewind();rounded.addRoundRect(0,0,w,h,a.dp(10),a.dp(10),Path.Direction.CW);
        }
        @Override protected void dispatchDraw(Canvas canvas){
            if(canvas.isHardwareAccelerated()){super.dispatchDraw(canvas);return;}
            int state=canvas.save();canvas.clipPath(rounded);super.dispatchDraw(canvas);canvas.restoreToCount(state);
        }
        void bind(Photo p){
            Bitmap bitmap=cache.get(p);
            if(bound!=p || bitmap!=null){
                bound=p;shown=bitmap;image.setImageBitmap(shown);
            }
            boolean chosen=selected.contains(p),done=catalog.saved.containsKey(p),resume=catalog.matched(p);
            boolean small=grid.getNumColumns()>=5;
            setForeground(chosen?selection:null);
            String name=catalog.failed.contains(p)?"点按重试":p.name.isEmpty()?"读取中…":p.name;
            String shortName=name;
            if((small || a.getResources().getConfiguration().fontScale>1.15f) && ready(p)){
                int dot=name.lastIndexOf('.');
                if(dot>0)shortName=name.substring(Math.max(0,dot-4),dot)+(Album.raw(name)?" R":"");
            }
            caption.setText(shortName);caption.setTextSize(small?10:11);
            caption.setPadding(a.dp(3),a.dp(small?5:15),a.dp(3),a.dp(small?2:6));
            check.setText(done?(small?"存":"已存"):chosen?"✓":resume?"续":"");
            check.setTextSize(done || resume && !chosen?10:small?12:15);
            check.setMinHeight(a.dp(small?18:24));check.setMinWidth(a.dp(small?18:24));
            check.setPadding(a.dp(small?2:4),0,a.dp(small?2:4),0);
            FrameLayout.LayoutParams badge=(FrameLayout.LayoutParams)check.getLayoutParams();
            badge.topMargin=badge.rightMargin=a.dp(small?3:6);
            check.setTextColor(done?WHITE:INK);
            android.graphics.drawable.GradientDrawable bg=a.shape(done?GREEN:chosen?LIME:resume?0xffffdc97:0x5012241d,15);
            bg.setStroke(a.dp(1.5f),chosen?LIME:WHITE);check.setBackground(bg);
            check.setVisibility(ready(p)?View.VISIBLE:View.INVISIBLE);
            setContentDescription(name+(done?" 已保存":chosen?" 已选中":resume?" 待续传":""));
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
        if(busy() || selected.isEmpty())return;
        saveFiles(new ArrayList<>(selected));
    }
    private void saveFiles(List<Photo> list){
        session.transferring=true;controls(false);
        save.setEnabled(true);save.setText("完成当前照片后停止");
        progress.setVisibility(View.VISIBLE);progress.setProgress(0);
        stat.setText("准备传输 "+list.size()+" 张照片…");
        a.diag.mark(SAVE);
        task=new Transfer(a,session,catalog,list,this);
        task.start();
    }
    @Override public void progress(String message,int value){
        stat.setText(message);progress.setProgress(value);
    }
    @Override public void stored(Photo p){
        selected.remove(p);catalog.pending.remove(p.key);imported++;repaint(p);
    }
    @Override public void finished(Transfer finished,Set<String> remaining){
        task=null;session.transferring=false;a.scheduleIdleDisconnect();controls(true);
        catalog.pending.clear();catalog.pending.addAll(remaining);
        if(chosenOnly || filter.fresh)rebuild();else{footer();repaint();schedule();}
        String report=finished.report();stat.setText(report);
        StringBuilder notes=new StringBuilder();
        if(finished.error!=null)notes.append("\n").append(finished.error).append("\n未完成的照片仍保持选中。");
        if(finished.smaller)notes.append("\n收到的 JPEG 小于目录标注尺寸。要全尺寸照片，请在机身关闭「调手机图尺寸」。");
        if(finished.untracked)notes.append("\n本机记录写入失败，下次连接时请核对待传照片。");
        if(notes.length()>0){
            if(dialog!=null)dialog.dismiss();
            dialog=new AlertDialog.Builder(a).setTitle(finished.error!=null?"传输暂停":"传输提示")
                    .setMessage(report+notes).setPositiveButton("知道了",null).show();
        }else a.toast(report+"  ·  Pictures/XTLink");
    }
}

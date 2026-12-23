package cn.xtlink.camera;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static cn.xtlink.camera.Diagnostics.Event.*;

/** One preview at a time, one immutable recipe per export batch. */
public final class StudioActivity extends Ui {
    static final String PHOTOS="studio-files";
    private static final int PICK=60,LUT=61,MAX=100;
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->new Thread(r,"XTLink-studio"));
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ArrayList<Uri> files=new ArrayList<>();
    private final TextView[] frames=new TextView[StudioEngine.BORDERS.length];
    private final TextView[] looks=new TextView[CubeLut.NAMES.length];
    private final CubeLut[] presets=new CubeLut[CubeLut.NAMES.length];
    private TextView count,previous,next,settings,percentage,export,choose,custom,options,caption,progressText;
    private LinearLayout panel,display;
    private ScrollView controls;
    private CheckBox exif;
    private SeekBar strength;
    private ImageView image;
    private ProgressBar progress;
    private int index,frame=1,look,edge=0;
    private boolean date=true,holding,loadingLut,exporting;
    private String signature="";
    private CubeLut imported;
    private volatile boolean closed,stop;
    private volatile int version;
    private Diagnostics diag;
    private Uri cachedUri;
    private StudioEngine.Source cached;
    private Bitmap original,preview;
    private final Runnable refresh=this::render;

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);initWindow();diag=XTLink.log(this);
        for(int i=1;i<presets.length;i++)presets[i]=CubeLut.preset(i);
        build();
        ArrayList<Uri> incoming=state==null?getIntent().getParcelableArrayListExtra(PHOTOS):
                state.getParcelableArrayList(PHOTOS);
        if(incoming!=null)for(Uri uri:incoming)addFile(files,uri);
        if(state!=null){
            frame=state.getInt("mat",1);look=state.getInt("look",0);edge=state.getInt("edge",0);
            index=Math.min(Math.max(0,state.getInt("index")),Math.max(0,files.size()-1));
            signature=state.getString("credit","");date=state.getBoolean("date",true);
            exif.setChecked(state.getBoolean("details",true));strength.setProgress(state.getInt("intensity",80));
        }
        update(0);
        if(files.isEmpty() && state==null)pick(false);
    }
    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);
        state.putParcelableArrayList(PHOTOS,new ArrayList<>(files));
        state.putInt("mat",frame);state.putInt("look",look<0?0:look);state.putInt("edge",edge);
        state.putInt("index",index);state.putString("credit",signature);state.putBoolean("date",date);
        state.putBoolean("details",exif.isChecked());state.putInt("intensity",strength.getProgress());
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration c){
        super.onConfigurationChanged(c);resize();
    }
    @Override protected void onDestroy(){
        closed=true;version++;worker.shutdownNow();handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
    @Override public void onBackPressed(){
        if(exporting){stopAfterCurrent();return;}
        super.onBackPressed();
    }
    private TextView small(String label,View.OnClickListener onClick){
        TextView b=action(label,0,GREEN,onClick);b.setTextSize(14);pad(b,5,6);
        b.setMinWidth(dp(48));b.setMaxLines(1);b.setEllipsize(TextUtils.TruncateAt.END);return b;
    }
    private void build(){
        LinearLayout top=row();pad(top,12,4);add(root,top,0);
        TextView back=small("返回",v->onBackPressed());leading(back,Glyph.Mark.BACK,18,3);top.addView(back);
        TextView head=text("照片工坊",18,INK,true);head.setGravity(Gravity.CENTER);flex(top,head,0);
        choose=small("选照片",v->pick(false));top.addView(choose);
        panel=col();root.addView(panel,new LinearLayout.LayoutParams(-1,0,1));
        display=col();panel.addView(display);display.setBackgroundColor(0xff13211d);
        image=new ImageView(this);image.setScaleType(ImageView.ScaleType.FIT_CENTER);image.setContentDescription("照片效果，按住对比原图");
        pad(image,10,10);display.addView(image,new LinearLayout.LayoutParams(-1,0,1));
        image.setOnTouchListener((v,event)->{
            if(preview==null || original==null || exporting)return false;
            if(event.getActionMasked()==MotionEvent.ACTION_DOWN){holding=true;image.setImageBitmap(original);return true;}
            if(event.getActionMasked()==MotionEvent.ACTION_UP || event.getActionMasked()==MotionEvent.ACTION_CANCEL){
                holding=false;image.setImageBitmap(preview);
                if(event.getActionMasked()==MotionEvent.ACTION_UP)v.performClick();
            }
            return true;
        });
        LinearLayout strip=row();pad(strip,14,0);add(display,strip,0);
        previous=small("上一张",v->move(-1));previous.setTextColor(LIME);strip.addView(previous);
        count=text("",13,WHITE,true);count.setGravity(Gravity.CENTER);flex(strip,count,0);
        next=small("下一张",v->move(1));next.setTextColor(LIME);strip.addView(next);
        LinearLayout side=col();panel.addView(side);
        controls=new ScrollView(this);side.addView(controls,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout content=col();pad(content,14,6);controls.addView(content,-1,-2);
        caption=text("",12,MUTED,false);caption.setMaxLines(2);caption.setGravity(Gravity.CENTER);
        caption.setEllipsize(TextUtils.TruncateAt.END);add(content,caption,4);
        LinearLayout heading=row();add(content,heading,2);
        flex(heading,text("相框",15,INK,true),0);
        exif=new CheckBox(this);exif.setText("EXIF 水印");exif.setTextSize(14);exif.setTextColor(GREEN);
        exif.setMinHeight(dp(48));exif.setButtonTintList(ColorStateList.valueOf(GREEN));exif.setChecked(true);
        exif.setOnCheckedChangeListener((v,on)->update(0));heading.addView(exif);
        options=small("署名与尺寸",v->options());options.setTextSize(13);options.setPadding(dp(12),0,dp(4),0);heading.addView(options);
        add(content,choices(frames,StudioEngine.BORDERS,true),0);
        LinearLayout adjustment=row();add(content,adjustment,2);
        flex(adjustment,text("调色",15,INK,true),0);
        custom=small("导入 LUT",v->lutChoice());custom.setMaxWidth(dp(180));adjustment.addView(custom);
        add(content,choices(looks,CubeLut.NAMES,false),0);
        LinearLayout slider=row();add(content,slider,2);
        percentage=text("强度 80%",13,GREEN,true);slider.addView(percentage);
        strength=new SeekBar(this);strength.setMax(100);strength.setProgress(80);
        strength.setProgressTintList(ColorStateList.valueOf(GREEN));strength.setThumbTintList(ColorStateList.valueOf(GREEN));
        strength.setMinHeight(dp(48));strength.setContentDescription("调色强度");flex(slider,strength,6);
        strength.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int p,boolean user){update(100);}
            public void onStartTrackingTouch(SeekBar b){}
            public void onStopTrackingTouch(SeekBar b){update(0);}
        });
        settings=text("",12,MUTED,false);settings.setGravity(Gravity.CENTER);add(content,settings,2);
        LinearLayout footer=col();footer.setBackgroundColor(WHITE);pad(footer,14,10);add(side,footer,0);
        progressText=text("",13,GREEN,true);progressText.setGravity(Gravity.CENTER);add(footer,progressText,0);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);add(footer,progress,3);
        progress.setVisibility(View.GONE);progressText.setVisibility(View.GONE);
        export=action("选择 JPEG 照片",DARK,WHITE,v->{
            if(exporting)stopAfterCurrent();else if(files.isEmpty())pick(false);else save();
        });
        export.setTextSize(16);export.setMinHeight(dp(52));add(footer,export,0);
        resize();
    }
    private LinearLayout choices(TextView[] views,String[] names,boolean mat){
        LinearLayout buttons=row();
        for(int i=0;i<views.length;i++){
            int ix=i;
            TextView b=small(names[i],v->{if(mat)frame=ix;else look=ix;update(0);});
            b.setTextSize(getResources().getConfiguration().fontScale>1.15f?12:14);
            b.setMinWidth(0);pad(b,1,5);views[i]=b;flex(buttons,b,i==0?0:5);
        }
        return buttons;
    }
    private void resize(){
        android.content.res.Configuration c=getResources().getConfiguration();
        boolean wide=c.screenWidthDp>=650 && c.screenWidthDp>c.screenHeightDp;
        panel.setOrientation(wide?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        display.setLayoutParams(new LinearLayout.LayoutParams(wide?0:-1,wide?-1:0,1));
        panel.getChildAt(1).setLayoutParams(new LinearLayout.LayoutParams(wide?dp(336):-1,wide?-1:
                Math.min(dp(404),Math.max(dp(228),dp(.51f*c.screenHeightDp)))));
    }
    private void highlight(TextView[] buttons,int selected){
        for(int i=0;i<buttons.length;i++){
            boolean active=i==selected;TextView b=buttons[i];b.setSelected(active);
            b.setBackground(ripple(active?DARK:WHITE,12));b.setTextColor(active?LIME:INK);
        }
    }
    private void move(int delta){
        if(exporting || loadingLut || index+delta<0 || index+delta>=files.size())return;
        index+=delta;resetPreview();update(0);
    }
    private void resetPreview(){
        original=null;preview=null;holding=false;image.setImageDrawable(null);
    }
    private StudioEngine.Recipe recipe(){
        return new StudioEngine.Recipe(frame,look<0?imported:presets[look],strength.getProgress(),
                exif.isChecked(),date,signature,StudioEngine.EDGES[edge]);
    }
    private void update(int wait){
        if(closed || exporting || loadingLut)return;
        version++;handler.removeCallbacks(refresh);
        boolean empty=files.isEmpty();
        count.setText(empty?"选择手机里的 JPEG":(index+1)+" / "+files.size()+"    按住看原图");
        previous.setEnabled(index>0);next.setEnabled(index+1<files.size());
        previous.setAlpha(previous.isEnabled()?1f:.4f);next.setAlpha(next.isEnabled()?1f:.4f);
        highlight(frames,frame);highlight(looks,look);
        custom.setText(imported==null?"导入 LUT":look<0?imported.name+"  ▾":"我的 LUT");
        strength.setEnabled(look!=0);percentage.setText(look==0?"原色":"强度 "+strength.getProgress()+"%");
        settings.setText("照片长边 ≤ "+StudioEngine.EDGES[edge]+" px  ·  另存 JPEG，保留原图");
        export.setText(empty?"选择 JPEG 照片":"导出 "+files.size()+" 张副本");
        export.setEnabled(empty || preview!=null || files.size()>1);
        export.setAlpha(export.isEnabled()?1f:.55f);
        if(empty){caption.setText("可一次选择多张，统一应用相框和调色");return;}
        if(preview==null)caption.setText("正在生成预览…");
        handler.postDelayed(refresh,wait);
    }
    private void render(){
        int task=version,number=index+1;Uri uri=files.get(index);
        StudioEngine.Recipe preset=recipe();
        worker.execute(()->{
            if(task!=version || closed)return;
            try{
                if(!uri.equals(cachedUri)){
                    cached=StudioEngine.read(getContentResolver(),uri,1320);
                    cachedUri=uri;
                }
                StudioEngine.Source src=cached;
                Bitmap result=StudioEngine.render(src,preset,1280,number,()->closed || task!=version);
                handler.post(()->{
                    if(task!=version || closed){result.recycle();return;}
                    preview=result;original=src.bitmap;
                    caption.setText(src.caption());
                    if(!holding)image.setImageBitmap(result);
                    export.setEnabled(true);export.setAlpha(1);
                });
            }catch(Exception | OutOfMemoryError e){
                if(closed || task!=version)return;
                diag.problem(EDIT_FAIL,e);
                handler.post(()->{
                    if(closed || task!=version)return;
                    resetPreview();caption.setText("此项无法预览，请重新选择 JPEG 或切换到下一张");
                    export.setEnabled(files.size()>1);export.setAlpha(files.size()>1?1f:.55f);
                });
            }
        });
    }
    private void options(){
        LinearLayout box=col();pad(box,22,8);
        add(box,text("署名",14,INK,true),0);
        EditText input=new EditText(this);input.setHint("可留空，最多 28 字");input.setSingleLine();
        input.setTextSize(15);input.setTextColor(INK);input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(28)});
        input.setText(signature);input.setMinHeight(dp(48));add(box,input,5);
        CheckBox when=new CheckBox(this);when.setText("在 EXIF 水印中显示拍摄日期");when.setTextColor(INK);
        when.setChecked(date);when.setMinHeight(dp(48));add(box,when,5);
        add(box,text("照片长边上限",14,INK,true),10);
        int[] draft={edge};
        LinearLayout row=row();add(box,row,6);
        TextView[] sizes=new TextView[3];
        for(int i=0;i<sizes.length;i++){
            int pos=i;
            sizes[i]=small(""+StudioEngine.EDGES[i],v->{draft[0]=pos;highlight(sizes,pos);});
            flex(row,sizes[i],i==0?0:6);
        }
        highlight(sizes,edge);
        add(box,text("按像素计算，边框另加。小图不放大，内存不足时降低分辨率。副本不会复制原文件的定位等附加信息。",13,MUTED,false),12);
        ScrollView wrap=new ScrollView(this);wrap.addView(box);
        new AlertDialog.Builder(this).setTitle("署名与尺寸").setView(wrap)
                .setPositiveButton("应用",(d,i)->{
                    signature=input.getText().toString().trim();date=when.isChecked();edge=draft[0];update(0);
                }).setNegativeButton("取消",null).show();
    }
    private void pick(boolean lut){
        if(exporting || loadingLut)return;
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType(lut?"*/*":"image/jpeg");
        i.addCategory(Intent.CATEGORY_OPENABLE);i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if(!lut)i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        try{startActivityForResult(i,lut?LUT:PICK);}
        catch(ActivityNotFoundException e){toast("系统缺少文件选择器");}
    }
    private static void addFile(List<Uri> list,Uri uri){
        if(uri!=null && "content".equals(uri.getScheme()) && !list.contains(uri) && list.size()<=MAX)list.add(uri);
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK || data==null || closed)return;
        if(request==LUT){
            Uri file=data.getData();
            if(file!=null && "content".equals(file.getScheme()))loadLut(file);
        }
        if(request!=PICK)return;
        ArrayList<Uri> selection=new ArrayList<>();
        ClipData clips=data.getClipData();
        if(clips!=null)for(int i=0;i<clips.getItemCount() && selection.size()<=MAX;i++)
            addFile(selection,clips.getItemAt(i).getUri());
        addFile(selection,data.getData());
        if(selection.isEmpty() || selection.size()>MAX){toast("请一次选择 1 到 100 张 JPEG");return;}
        files.clear();files.addAll(selection);index=0;resetPreview();update(0);
    }
    private void lutChoice(){
        if(imported==null){
            new AlertDialog.Builder(this).setTitle("导入 3D LUT")
                    .setMessage("选择 2 至 65 阶的 .cube 文件。建议使用适合 sRGB 照片的 LUT。只在本次工坊中使用。")
                    .setPositiveButton("选择文件",(d,i)->pick(true)).setNegativeButton("取消",null).show();
        }else new AlertDialog.Builder(this).setTitle("我的 LUT")
                .setItems(new String[]{"使用 "+imported.name,"选择其他 .cube 文件","移除当前 LUT"},(d,i)->{
                    if(i==1){pick(true);return;}
                    if(i==0)look=-1;
                    else{imported=null;if(look<0)look=0;}
                    update(0);
                }).setNegativeButton("取消",null).show();
    }
    private void loadLut(Uri uri){
        loadingLut=true;version++;handler.removeCallbacks(refresh);
        lock(true);export.setEnabled(false);export.setText("正在读取 LUT…");
        worker.execute(()->{
            CubeLut lut=null;
            try(InputStream in=getContentResolver().openInputStream(uri)){
                if(in!=null)lut=CubeLut.parse(in);
            }catch(Exception | OutOfMemoryError ex){diag.problem(EDIT_FAIL,ex);}
            CubeLut result=lut;
            handler.post(()->{
                if(closed)return;
                loadingLut=false;lock(false);
                if(result!=null){imported=result;look=-1;}
                else new AlertDialog.Builder(this).setTitle("没有导入 LUT")
                        .setMessage("文件无法读取或格式不符，请检查是否为 2 至 65 阶的标准 .cube 表。当前效果已保留。")
                        .setPositiveButton("知道了",null).show();
                update(0);
            });
        });
    }
    private void lock(boolean locked){
        choose.setEnabled(!locked);next.setEnabled(!locked);previous.setEnabled(!locked);
        for(TextView t:frames)t.setEnabled(!locked);
        for(TextView t:looks)t.setEnabled(!locked);
        exif.setEnabled(!locked);custom.setEnabled(!locked);options.setEnabled(!locked);strength.setEnabled(!locked);
        controls.setAlpha(locked?.55f:1f);
    }
    private void stopAfterCurrent(){
        stop=true;export.setEnabled(false);export.setText("正在完成当前副本…");
    }
    private void save(){
        if(loadingLut || exporting || files.isEmpty())return;
        version++;handler.removeCallbacks(refresh);exporting=true;stop=false;lock(true);
        diag.mark(EDIT);getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        progressText.setVisibility(View.VISIBLE);progress.setVisibility(View.VISIBLE);
        progress.setMax(files.size());progress.setProgress(0);progressText.setText("准备导出…");
        export.setText("完成当前副本后停止");
        StudioEngine.Recipe preset=recipe();List<Uri> batch=new ArrayList<>(files);
        worker.execute(()->{
            int count=0,reduced=0;String size="";
            List<Integer> failed=new ArrayList<>();
            String stamp=new java.text.SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.US).format(new Date());
            for(int i=0;i<batch.size() && !stop && !closed;i++){
                int n=i+1;
                handler.post(()->{
                    if(closed)return;
                    progress.setProgress(n-1);progressText.setText("导出副本   "+n+" / "+batch.size());
                });
                try{
                    StudioEngine.Copy out=StudioEngine.export(getContentResolver(),batch.get(i),preset,n,stamp,()->closed);
                    size=out.width+" × "+out.height;
                    if(out.reduced)reduced++;
                    count++;
                }catch(Exception | OutOfMemoryError e){
                    if(closed)return;
                    failed.add(n);diag.problem(EDIT_FAIL,e);
                    if(e instanceof OutOfMemoryError){stop=true;break;}
                }
            }
            if(closed)return;
            if(failed.isEmpty() && count==batch.size())diag.mark(EDIT_OK);
            int saved=count,skipped=batch.size()-count-failed.size();
            String msg=(saved>0?"保存至 "+StudioEngine.DESTINATION:"没有新增副本")+
                    (batch.size()==1 && saved==1?"\n"+size+" px":"")+
                    (reduced>0?"\n有 "+reduced+" 张因可用内存降低了尺寸。":"")+
                    (failed.isEmpty()?"":"\n导出失败的序号 "+failed+"。请检查格式、文件权限和存储空间。")+
                    (skipped>0?"\n已停止，剩下 "+skipped+" 张未处理。":"");
            handler.post(()->{
                if(closed)return;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                exporting=false;lock(false);progressText.setVisibility(View.GONE);progress.setVisibility(View.GONE);update(0);
                new AlertDialog.Builder(this).setTitle("已导出 "+saved+" 张副本").setMessage(msg)
                        .setPositiveButton("完成",null).show();
            });
        });
    }
}

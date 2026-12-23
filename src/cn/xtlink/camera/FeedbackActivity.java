package cn.xtlink.camera;

import android.app.AlertDialog;
import android.content.*;
import android.graphics.Typeface;
import android.content.res.ColorStateList;
import android.text.InputFilter;
import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.*;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Displays the exact local snapshot that the user can send, copy or export. */
public final class FeedbackActivity extends Ui {
    private static final int SAVE_TEXT=27;
    private static final String REPO="brandonRong/XTLink";
    private enum Site {
        GITCODE("GitCode","https://gitcode.com/"+REPO+"/issues/create"),
        GITHUB("GitHub","https://github.com/"+REPO+"/issues/new");
        final String label;
        final Uri page;
        Site(String label,String url){this.label=label;page=Uri.parse(url);}
        Uri issue(String reason,String report){
            return page.buildUpon()
                .appendQueryParameter("title","[XTLog] "+reason)
                .appendQueryParameter("body","映渡 · X-T3\n\n~~~text\n"+report+"\n~~~").build();
        }
    }
    private Diagnostics diag;
    private String pending;

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        initWindow();
        diag=XTLink.log(this);
        if(state!=null)pending=state.getString("export");
        render();
    }
    @Override protected void onSaveInstanceState(Bundle state){
        if(pending!=null)state.putString("export",pending);
        super.onSaveInstanceState(state);
    }
    private void openIssue(Site site,EditText reason,String report){
        String title=reason.getText().toString().replaceAll("[\\p{Z}\\s]+"," ").trim();
        if(title.isEmpty()){reason.setError("简单说一下遇到的问题");reason.requestFocus();return;}
        // Opening a form transmits the query. Never retry on another site without a tap.
        Intent intent=new Intent(Intent.ACTION_VIEW,site.issue(title,report)).addCategory(Intent.CATEGORY_BROWSABLE);
        try{startActivity(intent);}
        catch(ActivityNotFoundException|SecurityException ex){
            toast("无法打开 "+site.label+"，可改用另一平台或复制日志");
        }
    }
    private void feedbackForm(LinearLayout page,String report){
        LinearLayout box=col();pad(box,16,16);box.setBackground(shape(WHITE,20));add(page,box,10);
        TextView prompt=text("遇到了什么问题？",18,INK,true);add(box,prompt,0);
        EditText reason=new EditText(this);
        reason.setId(android.R.id.edit);
        prompt.setLabelFor(reason.getId());
        reason.setHint("例如，连上后打不开相册");
        reason.setHintTextColor(MUTED);
        reason.setTextSize(15);reason.setTextColor(INK);
        reason.setBackground(shape(PAPER,12));reason.setMinHeight(dp(53));pad(reason,12,12);
        reason.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        reason.setSingleLine(true);reason.setImeOptions(EditorInfo.IME_ACTION_DONE|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        reason.setFilters(new InputFilter[]{new InputFilter.LengthFilter(48)});
        add(box,reason,12);
        add(box,text("提交后内容公开，请勿填写个人信息。",13,MUTED,false),9);
        for(Site site:Site.values()){
            boolean main=site==Site.GITCODE;
            TextView send=action("前往 "+site.label+" 提交",main?GREEN:PALE,main?WHITE:GREEN,
                    v->openIssue(site,reason,report));
            send.setMinHeight(dp(52));add(box,send,main?13:8);
        }
        add(box,text("任选一个平台。问题和下方日志会随链接发给该网站，可能留在浏览记录中。请登录后在 "+REPO+" 核对并提交。",12,MUTED,false),10);
    }
    private void render(){
        root.removeAllViews();
        LinearLayout page=scrollPage();
        LinearLayout nav=row();add(page,nav,0);
        nav.addView(action("返回",0,GREEN,v->finish()));
        TextView title=text("日志反馈",19,INK,true);title.setGravity(Gravity.CENTER);flex(nav,title,0);
        String rows=diag.rows();
        TextView clear=action("清空",0,ALERT,v->confirmClear());
        clear.setEnabled(!rows.isEmpty());clear.setAlpha(rows.isEmpty()?.4f:1);nav.addView(clear);

        String tail=rows.trim();
        // GitCode has the longer path. Reserve up to 9 encoded characters per title unit.
        while(Site.GITCODE.issue("",diag.header()+"\n"+tail).toString().length()>1480 && tail.contains("\n"))
            tail=tail.substring(tail.indexOf('\n')+1);
        final String report=diag.header()+(tail.isEmpty()?"":"\n"+tail);
        if(!tail.isEmpty())feedbackForm(page,report);
        LinearLayout hero=col();pad(hero,17,12);hero.setBackground(shape(DARK,20));add(page,hero,14);
        LinearLayout header=row();add(hero,header,0);
        TextView local=text("本机诊断",18,WHITE,true);leading(local,Glyph.Mark.FEEDBACK,21,8);flex(header,local,0);
        Switch record=new Switch(this);record.setTextColor(LIME);record.setTextSize(13);
        record.setText(diag.enabled()?"记录中":"已暂停");record.setContentDescription("记录本机诊断日志");
        record.setMinHeight(dp(48));record.setSwitchPadding(dp(6));record.setChecked(diag.enabled());
        record.setThumbTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},new int[]{LIME,WHITE}));
        record.setTrackTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},new int[]{0xff679e7f,0xff6c837c}));
        record.setOnCheckedChangeListener((b,on)->{
            diag.enabled(on);record.setText(on?"记录中":"已暂停");
        });header.addView(record);
        add(hero,text("保留最近 32 条操作和错误。日志不含照片、文件名、位置、网络名称或设备编号。",13,0xffe0eee7,false),5);
        TextView label=text("发送内容预览",16,INK,true);label.setAccessibilityHeading(true);add(page,label,19);
        if(rows.isEmpty()){
            LinearLayout empty=col();pad(empty,18,22);empty.setBackground(shape(WHITE,17));add(page,empty,10);
            add(empty,text("还没有日志",16,INK,true),0);
            add(empty,text("开启记录后，回到首页重试一次连接或传图，再来这里查看。",14,MUTED,false),8);
            return;
        }
        String summary="行首数字是本次操作已用的毫秒数。";
        if(!tail.equals(rows.trim()))summary+="本次仅发送最近 "+tail.split("\n").length+" 条。";
        add(page,text(summary,13,MUTED,false),6);
        TextView log=text(report,12,INK,false);log.setTypeface(Typeface.MONOSPACE);
        log.setTextIsSelectable(true);log.setLineSpacing(dp(4),1);log.setBackground(shape(WHITE,17));pad(log,14,15);
        add(page,log,10);
        LinearLayout localActions=row();add(page,localActions,10);
        flex(localActions,action("复制日志",PALE,GREEN,v->copy(report)),0);
        flex(localActions,action("导出 TXT",PALE,GREEN,v->export(report)),10);
        add(page,text("没有网络时，可将日志保存到手机，稍后反馈。",13,MUTED,false),10);
    }
    private void confirmClear(){
        new AlertDialog.Builder(this).setTitle("清空本机日志？")
            .setMessage("已导出的文件、已提交的反馈、配对记录和照片都会保留。")
            .setNegativeButton("取消",null).setPositiveButton("清空",(d,i)->{diag.clear();render();}).show();
    }
    private void copy(String report){
        ClipboardManager clipboard=getSystemService(ClipboardManager.class);
        try{
            if(clipboard==null){toast("剪贴板不可用，请导出 TXT");return;}
            clipboard.setPrimaryClip(ClipData.newPlainText("XTLink",report));
            if(android.os.Build.VERSION.SDK_INT<33)toast("已复制日志");
        }catch(SecurityException blocked){toast("无法复制，请导出 TXT");}
    }

    private void export(String report){
        if(pending!=null)return;
        pending=report;
        try{
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/plain").putExtra(Intent.EXTRA_TITLE,"XTLink-"+XTLink.VERSION+".txt"),SAVE_TEXT);
        }catch(ActivityNotFoundException|SecurityException ex){pending=null;toast("无法打开文件选择器，请复制日志");}
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code!=SAVE_TEXT)return;
        String report=pending;pending=null;
        if(result!=RESULT_OK || report==null || data==null || data.getData()==null)return;
        Uri dest=data.getData();
        if(!ContentResolver.SCHEME_CONTENT.equals(dest.getScheme())){toast("请通过系统文件选择器保存");return;}
        ContentResolver resolver=getContentResolver();
        new Thread(()->{
            try{
                try(OutputStream out=resolver.openOutputStream(dest,"wt")){
                    if(out==null)throw new IOException();
                    out.write(report.getBytes(StandardCharsets.UTF_8));
                }
                runOnUiThread(()->toast("已导出日志"));
            }catch(IOException|RuntimeException e){runOnUiThread(()->toast("导出失败，请更换位置或复制日志"));}
        },"XTLink-export").start();
    }
}

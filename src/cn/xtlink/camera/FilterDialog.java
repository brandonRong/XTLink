package cn.xtlink.camera;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.view.*;
import android.widget.*;
import java.util.*;
import static cn.xtlink.camera.Ui.*;

/** Filters affect the visible set, never the user's existing selection. */
final class FilterDialog {
    interface Result{void apply(PhotoCatalog.Filter filter);}
    private final MainActivity a;
    private final PhotoCatalog catalog;
    private final PhotoCatalog.Filter draft;
    private final Result result;
    private AlertDialog panel,chooser;
    private TextView date,count,card;
    private int[] slots;
    private final TextView[] types=new TextView[4];

    FilterDialog(MainActivity a,PhotoCatalog catalog,PhotoCatalog.Filter current,Result result){
        this.a=a;this.catalog=catalog;this.draft=new PhotoCatalog.Filter(current);this.result=result;
    }
    void show(){
        LinearLayout page=a.col();a.pad(page,20,8);
        ScrollView scroll=new ScrollView(a);scroll.addView(page);
        a.add(page,a.text("文件格式",13,MUTED,true),10);
        LinearLayout formats=a.row();a.add(page,formats,8);
        String[] labels={"全部","JPEG","RAF","视频"};
        for(int i=0;i<labels.length;i++){
            int type=i;
            types[i]=a.action(labels[i],PALE,GREEN,v->{draft.type=type;refresh();});
            a.pad(types[i],2,6);types[i].setTextSize(a.getResources().getConfiguration().fontScale>1.1f?11:13);types[i].setMinWidth(0);a.flex(formats,types[i],i==0?0:6);
        }
        TreeSet<Integer> found=new TreeSet<>();
        for(Photo p:catalog.all)if(p.slot>0)found.add(p.slot);
        if(found.size()>1){
            slots=new int[found.size()+1];int index=1;for(int s:found)slots[index++]=s;
            a.add(page,a.text("存储卡",13,MUTED,true),14);
            card=a.action("",PALE,GREEN,v->pickCard());a.add(page,card,6);
        }
        if(draft.minStars!=0 || draft.protectedOnly)
            a.add(page,a.text("已应用机身精选，点重置可清除",13,GREEN,true),10);
        a.add(page,a.text("照片日期",13,MUTED,true),16);
        date=a.action("",PALE,GREEN,v->pickDate());a.add(page,date,8);
        CheckBox fresh=new CheckBox(a);
        fresh.setText("只看未保存");fresh.setTextColor(INK);fresh.setTextSize(15);
        fresh.setChecked(draft.fresh);fresh.setMinHeight(a.dp(48));
        fresh.setButtonTintList(ColorStateList.valueOf(GREEN));
        fresh.setOnCheckedChangeListener((v,checked)->{draft.fresh=checked;refresh();});
        a.add(page,fresh,10);
        count=a.text("",13,MUTED,false);a.add(page,count,4);
        refresh();
        panel=new AlertDialog.Builder(a).setTitle("筛选照片").setView(scroll)
                .setNegativeButton("取消",null)
                .setNeutralButton("重置",(d,i)->result.apply(new PhotoCatalog.Filter()))
                .setPositiveButton("应用",(d,i)->result.apply(draft)).show();
    }
    private void refresh(){
        for(int i=0;i<types.length;i++){
            boolean selected=draft.type==i;
            types[i].setSelected(selected);
            types[i].setBackground(a.ripple(selected?DARK:PALE,12));
            types[i].setTextColor(selected?WHITE:GREEN);
        }
        if(card!=null)card.setText(draft.slot==0?"全部存储卡":"卡 "+draft.slot);
        date.setText(draft.day==null?"全部日期":draft.day);
        int n=0;
        for(Photo p:catalog.all)if(catalog.ready.contains(p) && catalog.fits(p,draft))n++;
        String extra=catalog.failed.isEmpty()?"":" · "+catalog.failed.size()+" 张信息未读到";
        count.setText("符合条件 "+n+" 张"+extra+"\n筛选时保留已选照片。读卡器使用文件修改日期。");
    }
    private void pickCard(){
        String[] names=new String[slots.length];names[0]="全部存储卡";
        for(int i=1;i<slots.length;i++)names[i]="卡 "+slots[i];
        chooser=new AlertDialog.Builder(a).setTitle("按存储卡筛选").setItems(names,(d,i)->{
            draft.slot=slots[i];refresh();
        }).setNegativeButton("返回",null).show();
    }
    private void pickDate(){
        Map<String,Integer> counts=catalog.dates(draft);
        List<String> days=new ArrayList<>(counts.keySet());
        String[] choices=new String[days.size()+1];choices[0]="全部日期";
        for(int i=0;i<days.size();i++){
            String day=days.get(i);choices[i+1]=day+"      "+counts.get(day)+" 张";
        }
        chooser=new AlertDialog.Builder(a).setTitle("选择日期")
                .setItems(choices,(d,i)->{draft.day=i==0?null:days.get(i-1);refresh();})
                .setNegativeButton("返回",null).show();
    }
    void close(){
        if(chooser!=null)chooser.dismiss();
        if(panel!=null)panel.dismiss();
    }
}

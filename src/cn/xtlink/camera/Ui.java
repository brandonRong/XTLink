package cn.xtlink.camera;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.*;
import android.widget.*;

abstract class Ui extends Activity {
    static final int PAPER=0xfff5f5f1, INK=0xff192724, GREEN=0xff10634c, MUTED=0xff596963,
            PALE=0xffe5efe9, LIME=0xffcff786, WHITE=0xffffffff, ALERT=0xff9a3e23, DARK=0xff103d35;
    LinearLayout root;
    int dp(float d){return Math.round(getResources().getDisplayMetrics().density*d);}
    GradientDrawable shape(int color,int radius){
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color);bg.setCornerRadius(dp(radius));return bg;
    }
    Drawable ripple(int fill,int radius){
        return new RippleDrawable(ColorStateList.valueOf(0x30678874),shape(fill,radius),shape(WHITE,radius));
    }
    TextView text(String value,float size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);
        t.setIncludeFontPadding(false);t.setLineSpacing(dp(3),1);
        if(bold)t.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
        return t;
    }
    TextView action(String title,int bg,int fg,View.OnClickListener click){
        TextView t=text(title,15,fg,true);t.setGravity(Gravity.CENTER);
        t.setPadding(dp(11),dp(10),dp(11),dp(10));t.setMinHeight(dp(48));t.setMinWidth(dp(48));
        t.setBackground(ripple(bg,14));t.setOnClickListener(click);t.setFocusable(true);
        t.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View host,android.view.accessibility.AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(host,info);info.setClassName(Button.class.getName());
            }
        });
        return t;
    }
    void leading(TextView label,Glyph.Mark mark,int size,int gap){
        label.setCompoundDrawablePadding(dp(gap));
        label.setCompoundDrawablesRelativeWithIntrinsicBounds(new Glyph(mark,dp(size),label.getCurrentTextColor()),null,null,null);
    }
    LinearLayout scrollPage(){
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,-1));
        LinearLayout page=new LinearLayout(this){
            @Override protected void onMeasure(int w,int h){
                int inset=Math.max(dp(16),(MeasureSpec.getSize(w)-dp(488))/2);
                setPadding(inset,dp(8),inset,dp(24));
                super.onMeasure(w,h);
            }
        };
        page.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(page,new ScrollView.LayoutParams(-1,-2));
        return page;
    }
    LinearLayout col(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);return v;}
    LinearLayout row(){LinearLayout v=new LinearLayout(this);v.setGravity(Gravity.CENTER_VERTICAL);return v;}
    void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    void add(LinearLayout parent,View v,int gap){
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.topMargin=dp(gap);
        parent.addView(v,params);
    }
    void flex(LinearLayout p,View v,int gap){
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-2,1);params.leftMargin=dp(gap);p.addView(v,params);
    }
    void initWindow(){
        root=col();root.setBackgroundColor(PAPER);
        if(Build.VERSION.SDK_INT>=30){
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v,w)->{
                android.graphics.Insets i=w.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                v.setPadding(i.left,i.top,i.right,i.bottom);return WindowInsets.CONSUMED;
            });
        }
        setContentView(root);
    }
    void toast(String message){Toast.makeText(this,message,Toast.LENGTH_SHORT).show();}
}

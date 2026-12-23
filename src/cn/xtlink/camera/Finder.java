package cn.xtlink.camera;

import android.content.Context;
import android.graphics.*;
import android.view.*;

/** Never stretch the image. Letterbox taps do not set a focus point. */
final class Finder extends View {
    interface Tap{void focus(int x,int y);}
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF image=new RectF();
    private final Tap onTap;
    private final float density;
    private final int slop;
    private float startX,startY;
    private int col,row;
    private Bitmap frame;
    boolean thirds=true;
    Finder(Context context,Tap action){
        super(context);
        density=getResources().getDisplayMetrics().density;
        slop=ViewConfiguration.get(context).getScaledTouchSlop();
        onTap=action;
        setBackgroundColor(0xff07110f);setClickable(true);
        setContentDescription("相机取景区，轻点画面请求对焦");
    }
    void update(Bitmap b){frame=b;fit();invalidate();}
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
        super.onSizeChanged(w,h,oldW,oldH);fit();
    }
    private void fit(){
        image.setEmpty();
        if(frame==null)return;
        float w=frame.getWidth(),h=frame.getHeight();
        float k=Math.min(getWidth()/w,getHeight()/h);
        float x=(getWidth()-w*k)/2,y=(getHeight()-h*k)/2;
        image.set(x,y,x+w*k,y+h*k);
    }
    void point(int x,int y){col=x;row=y;invalidate();}
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);
        if(frame==null){
            paint.setStyle(Paint.Style.FILL);paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(15*density);paint.setColor(0xffd1e4dc);
            c.drawText("等待相机画面",getWidth()/2f,getHeight()/2f,paint);
            return;
        }
        float x=image.left,y=image.top;paint.setColor(Color.WHITE);
        c.drawBitmap(frame,null,image,paint);
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Math.max(1,density*.55f));
        if(thirds){
            paint.setColor(0x74ffffff);
            for(int i=1;i<=2;i++){
                float xx=x+image.width()*i/3,yy=y+image.height()*i/3;
                c.drawLine(xx,y,xx,image.bottom,paint);c.drawLine(x,yy,image.right,yy,paint);
            }
        }
        if(col>0 && row>0){
            float cx=x+image.width()*col/14f,cy=y+image.height()*row/8f;
            float radius=Math.min(image.width()/16,image.height()/10);
            for(int i=0;i<2;i++){
                paint.setColor(i==0?0xb0122019:Ui.LIME);
                paint.setStrokeWidth(density*(i==0?3:1.5f));
                c.drawRect(cx-radius,cy-radius,cx+radius,cy+radius,paint);
            }
        }
    }
    @Override public boolean performClick(){super.performClick();return true;}
    @Override public boolean onTouchEvent(MotionEvent e){
        if(frame==null || !isEnabled())return false;
        float x=e.getX(),y=e.getY();
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN){
            startX=x;startY=y;return image.contains(x,y);
        }
        if(e.getActionMasked()==MotionEvent.ACTION_UP && image.contains(x,y) &&
                Math.hypot(startX-x,startY-y)<slop){
            performClick();
            int cx=Math.min(13,Math.max(1,Math.round(14*(x-image.left)/image.width())));
            int cy=Math.min(7,Math.max(1,Math.round(8*(y-image.top)/image.height())));
            onTap.focus(cx,cy);
        }
        return true;
    }
}

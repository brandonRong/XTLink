package cn.xtlink.camera;

import android.content.Context;
import android.view.*;
import android.widget.GridView;

/** Horizontal motion starts a selection; a vertical swipe remains an ordinary GridView scroll. */
final class RangeGrid extends GridView {
    interface Listener {
        boolean start(int position);
        void range(int from,int to);
        void finish(boolean cancelled);
    }
    private final Listener listener;
    private final int slop,edge,step;
    private float downX,downY;
    private int anchor=-1,last=-1,x,y,scroll;
    private boolean dragging;
    private final Runnable tick=new Runnable(){
        @Override public void run(){
            if(!dragging || scroll==0 || !canScrollVertically(scroll))return;
            scrollListBy(step*scroll);selectPoint();postOnAnimation(this);
        }
    };
    RangeGrid(Context context,Listener listener){
        super(context);this.listener=listener;
        slop=ViewConfiguration.get(context).getScaledTouchSlop();
        float density=getResources().getDisplayMetrics().density;
        edge=Math.round(38*density);step=Math.max(1,Math.round(4*density));
    }
    boolean dragging(){return dragging;}
    private void selectPoint(){
        int pos=pointToPosition(x,y);
        if(pos<0 || pos==last)return;
        last=pos;listener.range(anchor,pos);
    }
    void endDrag(boolean cancel){
        removeCallbacks(tick);scroll=0;anchor=last=-1;
        if(dragging){dragging=false;listener.finish(cancel);}
    }
    @Override protected void onDetachedFromWindow(){endDrag(false);super.onDetachedFromWindow();}
    @Override public boolean onTouchEvent(MotionEvent event){
        int action=event.getActionMasked();
        x=Math.round(event.getX());y=Math.round(event.getY());
        if(action==MotionEvent.ACTION_DOWN){
            endDrag(true);downX=x;downY=y;anchor=pointToPosition(x,y);
        }else if(action==MotionEvent.ACTION_POINTER_DOWN){
            boolean active=dragging;endDrag(true);if(active)return true;
        }else if(action==MotionEvent.ACTION_MOVE && anchor>=0){
            float dx=Math.abs(x-downX),dy=Math.abs(y-downY);
            if(!dragging && dy>slop && dy>=dx)anchor=-1;
            if(!dragging && anchor>=0 && dx>slop && dx>1.3f*dy){
                if(!listener.start(anchor)){anchor=-1;return super.onTouchEvent(event);}
                MotionEvent cancel=MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);super.onTouchEvent(cancel);cancel.recycle();
                dragging=true;getParent().requestDisallowInterceptTouchEvent(true);
                last=anchor;listener.range(anchor,anchor);
            }
            if(dragging){
                selectPoint();
                int next=y<edge?-1:y>getHeight()-edge?1:0;
                if(next!=scroll){
                    scroll=next;removeCallbacks(tick);
                    if(next!=0)postOnAnimation(tick);
                }
                return true;
            }
        }else if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL){
            boolean active=dragging;endDrag(action==MotionEvent.ACTION_CANCEL);
            if(active)return true;
        }
        return super.onTouchEvent(event);
    }
}

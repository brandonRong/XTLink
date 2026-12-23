package cn.xtlink.camera;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Small line icons, all drawn on the same 24-unit grid. */
final class Glyph extends Drawable {
    enum Mark { STUDIO, FEEDBACK, HELP, BLUETOOTH, CAMERA, WIFI, SETTINGS, USB, CARD, NEXT, BACK, ORDER }
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path=new Path();
    private final Mark mark;
    private final int size;

    Glyph(Mark mark,int size,int color){
        this.mark=mark;this.size=size;
        p.setColor(color);p.setStrokeWidth(1.8f);p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);p.setStyle(Paint.Style.STROKE);
    }
    @Override public int getIntrinsicWidth(){return size;}
    @Override public int getIntrinsicHeight(){return size;}
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    @Override public void setAlpha(int alpha){p.setAlpha(alpha);invalidateSelf();}
    @Override public void setColorFilter(ColorFilter filter){p.setColorFilter(filter);invalidateSelf();}

    @Override public void draw(Canvas c){
        Rect box=getBounds();c.save();
        c.translate(box.left,box.top);c.scale(box.width()/24f,box.height()/24f);
        path.rewind();
        switch(mark){
            case FEEDBACK:
                path.moveTo(7,18);path.lineTo(3,21);path.lineTo(3,7);path.quadTo(3,4,6,4);
                path.lineTo(18,4);path.quadTo(21,4,21,7);path.lineTo(21,15);
                path.quadTo(21,18,18,18);path.close();
                c.drawLine(8,9,16,9,p);c.drawLine(8,13,13,13,p);break;
            case HELP:
                c.drawCircle(12,12,9.5f,p);c.drawPoint(12,17,p);
                path.moveTo(9.5f,9.5f);path.cubicTo(9.7f,6,15,6.3f,15,9.5f);
                path.cubicTo(15,11.5f,12,11.6f,12,13.5f);break;
            case BLUETOOTH:
                path.moveTo(5,6);path.lineTo(18,17);path.lineTo(11,22);
                path.lineTo(11,2);path.lineTo(18,7);path.lineTo(5,18);break;
            case STUDIO:
                c.drawRoundRect(3,4,21,20,3,3,p);c.drawCircle(8,9,1.45f,p);
                path.moveTo(4,17);path.lineTo(9,13);path.lineTo(12,15);
                path.lineTo(16,10);path.lineTo(21,15);break;
            case CAMERA:
                path.moveTo(4,7);path.lineTo(7,7);path.lineTo(9,4);path.lineTo(15,4);
                path.lineTo(17,7);path.lineTo(20,7);path.quadTo(22,7,22,9);
                path.lineTo(22,18);path.quadTo(22,20,20,20);path.lineTo(4,20);
                path.quadTo(2,20,2,18);path.lineTo(2,9);path.quadTo(2,7,4,7);
                c.drawCircle(12,13,3.7f,p);break;
            case WIFI:
                for(int radius=5;radius<=15;radius+=5)
                    c.drawArc(12-radius,20-radius,12+radius,20+radius,229,82,false,p);
                c.drawPoint(12,19.5f,p);break;
            case SETTINGS:
                c.drawLine(4,7,8,7,p);c.drawCircle(10.5f,7,2.5f,p);c.drawLine(13,7,20,7,p);
                c.drawLine(4,17,12,17,p);c.drawCircle(14.5f,17,2.5f,p);c.drawLine(17,17,20,17,p);break;
            case USB:
                c.drawRoundRect(6,8,18,18,2,2,p);c.drawLine(12,18,12,22,p);
                path.moveTo(8,8);path.lineTo(8,2);path.lineTo(16,2);path.lineTo(16,8);
                c.drawLine(10,13,14,13,p);break;
            case CARD:
                path.moveTo(5,8);path.lineTo(10,3);path.lineTo(18,3);
                path.quadTo(20,3,20,5);path.lineTo(20,19);path.quadTo(20,21,18,21);
                path.lineTo(7,21);path.quadTo(5,21,5,19);path.close();
                for(int x=10;x<=16;x+=3)c.drawLine(x,6.5f,x,10,p);break;
            case NEXT:
                path.moveTo(9,6);path.lineTo(15,12);path.lineTo(9,18);break;
            case BACK:
                path.moveTo(15,6);path.lineTo(9,12);path.lineTo(15,18);break;
            case ORDER:
                path.moveTo(3,8);path.lineTo(7,4);path.lineTo(11,8);c.drawLine(7,4,7,20,p);
                path.moveTo(13,16);path.lineTo(17,20);path.lineTo(21,16);c.drawLine(17,4,17,20,p);break;
        }
        c.drawPath(path,p);
        c.restore();
    }
}

package cn.xtlink.camera;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Front elevation on a 320 by 184 drawing surface, scaled without stretching. */
final class CameraArt extends View {
    private static final int INK=0xff101616, EDGE=0xff555e5e, SILVER=0xffcbd1ce;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path finder=new Path(),grip=new Path();
    private final Shader glow=new RadialGradient(160,94,153,0x6561ae8e,0x0061ae8e,Shader.TileMode.CLAMP);
    private final Shader metal=new LinearGradient(40,0,280,0,
            new int[]{0xff939e9e,0xffe6e7e2,0xffb8c1c0,0xffe2e5df,0xff8d9999},null,Shader.TileMode.CLAMP);
    private final Shader leather=new LinearGradient(0,65,0,156,0xff41494a,0xff141b1c,Shader.TileMode.CLAMP);
    private final Shader rim=new LinearGradient(0,-66,0,66,
            new int[]{0xff959e9f,0xff454d4c,INK,0xff525c5a},null,Shader.TileMode.CLAMP);
    private final Shader glass=new RadialGradient(-6,-7,49,
            new int[]{0xff070e17,0xff152e39,0xff486461,0xff152735,0xff081219,0xff16413b},
            new float[]{0f,.35f,.60f,.69f,.92f,1f},Shader.TileMode.CLAMP);
    private final Shader reflection=new LinearGradient(-18,-33,16,25,0x99a1ecdf,0x0017b4a8,Shader.TileMode.CLAMP);

    CameraArt(Context context){
        super(context);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        p.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));
        finder.moveTo(99,49);finder.lineTo(122,19);finder.quadTo(124,16,128,16);
        finder.lineTo(192,16);finder.quadTo(196,16,198,19);finder.lineTo(221,49);finder.close();
        grip.moveTo(38,70);grip.quadTo(38,61,47,61);grip.lineTo(73,61);
        grip.quadTo(84,61,86,72);grip.lineTo(93,137);grip.quadTo(94,148,84,148);
        grip.lineTo(48,148);grip.quadTo(38,148,38,138);grip.close();
    }
    private void rect(Canvas c,float l,float t,float r,float b,float corner,int color){
        p.setColor(color);c.drawRoundRect(l,t,r,b,corner,corner,p);
    }
    private void disk(Canvas c,float x,float y,float radius,int color){
        p.setColor(color);c.drawCircle(x,y,radius,p);
    }
    private void dial(Canvas c,int x){
        rect(c,x+12,23,x+31,28,2,EDGE);
        rect(c,x,27,x+43,44,3,INK);
        rect(c,x+1,28,x+42,39,1,SILVER);
        for(int i=2;i<=40;i+=3)rect(c,x+i,29,x+i+1.4f,38,0,EDGE);
        rect(c,x+1,40,x+42,42,0,SILVER);
    }
    private void markings(Canvas c){
        c.save();c.scale(1,.56f,160,94);
        p.setShader(glow);c.drawCircle(160,94,153,p);p.setShader(null);c.restore();
        p.setColor(0x6696ccb5);p.setStrokeWidth(1.2f);
        // Mirrored focus brackets, one in each corner.
        for(int x=-1;x<=1;x+=2)for(int y=-1;y<=1;y+=2){
            c.save();c.translate(160,94);c.scale(x,y);
            c.drawLine(133,48,149,48,p);c.drawLine(149,48,149,32,p);
            c.restore();
        }
        p.setColor(0x5503130f);c.drawOval(36,145,285,174,p);
        p.setColor(0x6603130f);c.drawOval(65,150,256,170,p);
    }
    private void body(Canvas c){
        rect(c,133,11,187,22,2,INK);rect(c,136,12,184,14,1,SILVER);
        dial(c,67);dial(c,212);
        rect(c,46,33,65,45,3,INK);rect(c,49,31,62,34,1,0xffe3764f);
        rect(c,32,51,288,62,5,EDGE);rect(c,34,52,286,57,2,SILVER);
        rect(c,40,43,280,156,10,INK);
        p.setShader(metal);c.drawRoundRect(41,43,279,153,9,9,p);
        c.drawPath(finder,p);p.setShader(null);
        rect(c,47,43,100,44.5f,1,0xbaffffff);rect(c,220,43,273,44.5f,1,0xbaffffff);
        rect(c,124,18,196,19.5f,1,0xaaffffff);
        rect(c,41,67,279,148,4,INK);
        p.setShader(leather);c.drawRoundRect(42,69,278,146,4,4,p);p.setShader(null);
        p.setColor(0x5505100f);p.setStrokeWidth(1.3f);
        for(int y=73;y<145;y+=4)for(int x=226+(y%8);x<276;x+=5)c.drawPoint(x,y,p);
        p.setColor(INK);c.drawPath(grip,p);
        for(int y=67;y<145;y+=4)rect(c,44,y,74+(y-67)*.10f,y+1.4f,.7f,0xff303938);
        rect(c,45,64,78,65,1,EDGE);
        disk(c,57,54,6,EDGE);disk(c,57,54,4,INK);disk(c,56,53,1.8f,0xffa8c3c1);
        rect(c,75,50,98,58,4,INK);
        for(int x=78;x<96;x+=3)rect(c,x,51,x+1,57,0,EDGE);
        p.setColor(INK);p.setTextSize(13);c.drawText("X-T3",234,60,p);
        disk(c,254,92,10,INK);disk(c,254,92,8,EDGE);disk(c,254,92,6,INK);
        disk(c,247,128,11,INK);disk(c,247,128,8,EDGE);
        rect(c,245,115,249,129,2,SILVER);disk(c,247,128,5,INK);
        disk(c,225,75,2.5f,0xffef6d48);
    }
    private void lens(Canvas c){
        c.save();c.translate(161,103);
        disk(c,0,3,69,0x88040d0c);disk(c,0,0,68,INK);
        p.setShader(rim);c.drawCircle(0,0,66,p);p.setShader(null);
        disk(c,0,0,63,INK);disk(c,0,0,61,0xff323b3d);
        p.setStrokeWidth(1.2f);p.setColor(0xff6d7676);
        c.save();
        for(int i=0;i<120;i++){c.drawLine(0,-61,0,i%5==0?-54:-56,p);c.rotate(3);}
        c.restore();
        rect(c,-4,-63,4,-60,1,0xfff2815b);
        disk(c,0,0,53,INK);disk(c,0,0,48,EDGE);disk(c,0,0,46,0xff080f13);
        p.setShader(glass);c.drawCircle(0,0,42,p);p.setShader(null);
        disk(c,0,0,24,0xff112127);disk(c,0,0,22,0xff1a4243);
        disk(c,0,0,19,0xff0d171d);disk(c,0,0,13,0xff050b0f);
        c.rotate(-34);p.setShader(reflection);
        c.drawOval(-27,-36,27,-5,p);p.setShader(null);
        disk(c,-5,-26,6,0xbbe6fff8);disk(c,4,-18,2,0x99f2ffff);
        disk(c,0,26,3,0xcc9bb3e0);disk(c,-4,21,1.6f,Ui.LIME);
        c.restore();
    }
    @Override protected void onDraw(Canvas c){
        float scale=Math.min(getWidth()/320f,getHeight()/184f);
        c.save();c.translate((getWidth()-320*scale)/2,(getHeight()-184*scale)/2);
        c.scale(scale,scale);markings(c);body(c);lens(c);c.restore();
    }
}

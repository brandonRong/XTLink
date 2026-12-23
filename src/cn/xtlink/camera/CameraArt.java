package cn.xtlink.camera;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.widget.ImageView;

/** Raphaell77, X-T3-3.jpg (CC BY-SA 4.0). Source and attribution in Help. */
final class CameraArt extends ImageView {
    private final Paint fade=new Paint();
    private final Path corners=new Path();

    CameraArt(Context context){
        super(context);
        setImageResource(R.drawable.xt3_silver);
        setAdjustViewBounds(true);
        setScaleType(ScaleType.CENTER_CROP);
        setContentDescription("银色富士 X-T3 相机实拍");
    }

    @Override protected void onSizeChanged(int width,int height,int oldWidth,int oldHeight){
        super.onSizeChanged(width,height,oldWidth,oldHeight);
        float r=24*getResources().getDisplayMetrics().density;
        corners.reset();
        corners.addRoundRect(0,0,width,height,new float[]{r,r,r,r,0,0,0,0},Path.Direction.CW);
        if(height>0)fade.setShader(new LinearGradient(0,height*.72f,0,height,
                new int[]{Ui.DARK & 0x00ffffff,(Ui.DARK & 0x00ffffff)|0x88000000,Ui.DARK},
                new float[]{0,.55f,1},Shader.TileMode.CLAMP));
    }

    @Override protected void onDraw(Canvas canvas){
        int save=canvas.save();
        canvas.clipPath(corners);
        super.onDraw(canvas);
        canvas.drawRect(0,getHeight()*.72f,getWidth(),getHeight(),fade);
        canvas.restoreToCount(save);
    }
}

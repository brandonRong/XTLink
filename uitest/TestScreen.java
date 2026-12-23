package cn.xtlink.camera;

import android.app.*;
import android.content.*;
import android.database.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.*;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.*;

final class TestScreen {
    static List<TextView> texts(View v){
        List<TextView> result=new ArrayList<>();
        if(v.getVisibility()!=View.VISIBLE)return result;
        if(v instanceof TextView)result.add((TextView)v);
        if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++)
            result.addAll(texts(((ViewGroup)v).getChildAt(i)));
        return result;
    }
    static <T extends View> T first(View root,Class<T> type){
        if(type.isInstance(root))return type.cast(root);
        if(root instanceof ViewGroup)for(int i=0;i<((ViewGroup)root).getChildCount();i++){
            T sub=first(((ViewGroup)root).getChildAt(i),type);if(sub!=null)return sub;
        }
        return null;
    }
    static boolean has(View v,String s){
        for(TextView text:texts(v))if(text.getText().toString().contains(s))return true;
        return false;
    }
    static String describe(View v){
        StringBuilder s=new StringBuilder();
        for(TextView t:texts(v))s.append(" | ").append(t.getText());return s.toString();
    }
    static TextView button(View v,String text){
        for(TextView t:texts(v))if(t.isClickable() && t.getText().toString().startsWith(text))return t;
        throw new AssertionError("no "+text+" in "+describe(v));
    }
    static void click(View v,String s)throws Exception{
        TextView target=button(v,s);assertTrue("disabled "+s+" in "+describe(v),target.isEnabled());
        if(target instanceof CheckBox){
            CheckBox c=(CheckBox)target;boolean before=c.isChecked();c.performClick();assertNotEquals(before,c.isChecked());
        }else assertTrue(target.performClick());
        settle(45);
    }
    static void settle(long ms)throws Exception{
        long end=System.nanoTime()+ms*1000000L;
        do{ShadowLooper.idleMainLooper(15,TimeUnit.MILLISECONDS);Thread.sleep(10);}while(System.nanoTime()<end);
    }
    static void waitFor(View root,BooleanSupplier test)throws Exception{
        long end=System.nanoTime()+9000000000L;
        while(!test.getAsBoolean()){
            if(System.nanoTime()>end)fail(describe(root));settle(25);
        }
        settle(50);
    }
    static AlertDialog popup(){
        AlertDialog d=(AlertDialog)ShadowDialog.getLatestDialog();assertTrue(d!=null && d.isShowing());return d;
    }
    static void item(String contains)throws Exception{
        ListView list=popup().getListView();assertNotNull(list);
        for(int i=0;i<list.getCount();i++)if(list.getItemAtPosition(i).toString().contains(contains)){
            list.performItemClick(list.getChildAt(i),i,list.getItemIdAtPosition(i));settle(65);return;
        }
        fail("item "+contains);
    }
    static void yes()throws Exception{
        popup().getButton(DialogInterface.BUTTON_POSITIVE).performClick();settle(50);
    }
    static void insets(Ui a){
        View root=a.getWindow().getDecorView();
        if(root.getWidth()!=1440)return;
        a.root.dispatchApplyWindowInsets(new WindowInsets.Builder()
            .setInsets(WindowInsets.Type.statusBars()|WindowInsets.Type.displayCutout(),Insets.of(0,120,0,0))
            .setInsets(WindowInsets.Type.navigationBars(),Insets.of(0,0,0,80))
            .setVisible(WindowInsets.Type.systemBars(),true).build());
        ShadowLooper.idleMainLooper();
    }
    static void capture(View v,String name)throws Exception{
        int w=v.getWidth(),h=v.getHeight();
        for(TextView t:texts(v))if(t.isClickable() && !(t instanceof EditText) && t.getLayout()!=null){
            for(int i=0;i<t.getLineCount();i++)assertEquals("clipped "+t.getText(),0,t.getLayout().getEllipsisCount(i));
            int[] at=new int[2];t.getLocationOnScreen(at);
            assertTrue("outside "+t.getText()+" "+at[0]+" "+t.getWidth(),at[0]>=0 && at[0]+t.getWidth()<=w);
        }
        String dir=System.getenv("XT_SCREENS");if(dir==null)return;
        Bitmap b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);v.draw(new Canvas(b));
        try(FileOutputStream f=new FileOutputStream(new File(dir,name+".png"))){assertTrue(b.compress(Bitmap.CompressFormat.PNG,100,f));}
        if(w>640){
            Bitmap small=Bitmap.createScaledBitmap(b,540,(int)(540L*h/w),true);
            try(FileOutputStream f=new FileOutputStream(new File(dir,name+"-small.png"))){assertTrue(small.compress(Bitmap.CompressFormat.PNG,100,f));}
            small.recycle();
        }
        b.recycle();
    }
    public static class Sink extends ContentProvider {
        public boolean onCreate(){return true;}
        public String getType(Uri u){return "image/jpeg";}
        public final List<ContentValues> opened=new ArrayList<>();
        public final Set<Integer> published=new HashSet<>(),deleted=new HashSet<>();
        public long bytes;
        public Uri insert(Uri u,ContentValues v){
            assertEquals(1,v.getAsInteger("is_pending").intValue());opened.add(new ContentValues(v));
            return ContentUris.withAppendedId(u,opened.size());
        }
        public int update(Uri u,ContentValues v,String s,String[] args){
            assertEquals(0,v.getAsInteger("is_pending").intValue());published.add((int)ContentUris.parseId(u));return 1;
        }
        public int delete(Uri u,String s,String[] args){
            deleted.add((int)ContentUris.parseId(u));return 1;
        }
        public Cursor query(Uri u,String[] columns,String s,String[] args,String sort){
            MatrixCursor c=new MatrixCursor(columns);
            if(published.contains((int)ContentUris.parseId(u))){
                MatrixCursor.RowBuilder row=c.newRow();
                for(String col:columns)row.add(col.equals("_size")?bytes:0);
            }
            return c;
        }
    }
}

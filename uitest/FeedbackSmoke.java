import android.app.*;
import android.content.*;
import android.net.Uri;
import android.view.View;
import android.widget.*;
import cn.xtlink.camera.FeedbackActivity;
import cn.xtlink.camera.MainActivity;
import java.io.ByteArrayOutputStream;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.*;
import static org.junit.Assert.*;

/** All output is captured by Android shadows. No browser, public posts, real device or account. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, qualifiers="zh-rCN-w400dp-h880dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class FeedbackSmoke {
    private static View root(Activity a){return a.getWindow().getDecorView();}
    private static String preview(View root){
        for(TextView t:XtSmoke.texts(root)){
            String text=t.getText().toString();
            if(text.startsWith("XTLink "))return text;
        }
        return "";
    }
    private static void setupFailure(int repeats){
        try(ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()){
            for(int i=0;i<repeats;i++)XtSmoke.press(root(c.get()),"USB 直连");
            XtSmoke.press(root(c.get()),"日志反馈");
            Intent navigation=Shadows.shadowOf(c.get()).getNextStartedActivity();
            assertEquals(FeedbackActivity.class.getName(),navigation.getComponent().getClassName());
            assertNull(navigation.getData());
        }
    }
    @Test public void gitCodeIsFirstAndOnlyTheChosenSiteGetsThePreview() throws Exception{
        setupFailure(1);
        try(ActivityController<FeedbackActivity> c=Robolectric.buildActivity(FeedbackActivity.class).setup()){
            FeedbackActivity a=c.get();View root=root(a);
            assertNull(Shadows.shadowOf(a).getNextStartedActivity());
            String log=preview(root);
            String version=a.getPackageManager().getPackageInfo(a.getPackageName(),0).versionName;
            assertTrue(log,log.startsWith("XTLink "+version+" / X-T3 / "));
            assertTrue(log.contains("USB_MISSING"));assertTrue(log.contains("API 35"));
            List<String> actions=new ArrayList<>();
            for(TextView v:XtSmoke.texts(root))if(v.hasOnClickListeners()&&v.getText().toString().contains("提交"))
                actions.add(v.getText().toString());
            assertEquals(Arrays.asList("前往 GitCode 提交","前往 GitHub 提交"),actions);
            EditText edit=a.findViewById(android.R.id.edit);
            edit.setText(" 　");
            for(String label:actions){
                XtSmoke.press(root,label);
                assertNull("an empty form must stay local",Shadows.shadowOf(a).getNextStartedActivity());
            }
            String reason="连接失败 #3 &title=第二个? +% /中文 📷";
            edit.setText(reason);
            XtSmoke.press(root,"前往 GitCode 提交");
            assertIssue(a,"gitcode.com","create",reason,log);
            assertEquals(reason,edit.getText().toString());
            XtSmoke.press(root,"前往 GitHub 提交");
            assertIssue(a,"github.com","new",reason,log);
            assertFalse(a.getSharedPreferences("diagnostics_v1",0).getAll().toString().contains(reason));
        }
    }
    @Test public void returningFromGitCodeKeepsTheDraftForManualFallback(){
        setupFailure(1);
        try(ActivityController<FeedbackActivity> c=Robolectric.buildActivity(FeedbackActivity.class).setup()){
            FeedbackActivity a=c.get();
            String log=preview(root(a));
            ((EditText)a.findViewById(android.R.id.edit)).setText("  重连  后没有缩略图  ");
            XtSmoke.press(root(a),"前往 GitCode 提交");
            assertIssue(a,"gitcode.com","create","重连 后没有缩略图",log);
            c.pause().stop().restart().start().resume();
            ShadowLooper.idleMainLooper();
            assertNull(Shadows.shadowOf(a).getNextStartedActivity());
            assertEquals(log,preview(root(a)));
            XtSmoke.press(root(a),"前往 GitHub 提交");
            assertIssue(a,"github.com","new","重连 后没有缩略图",log);
        }
    }
    private static void assertIssue(Activity a,String site,String path,String reason,String log){
        ShadowActivity shadow=Shadows.shadowOf(a);
        Intent out=shadow.getNextStartedActivity();
        assertNotNull(out);assertNull("one tap must not open both sites",shadow.getNextStartedActivity());
        assertEquals(Intent.ACTION_VIEW,out.getAction());
        assertTrue(out.hasCategory(Intent.CATEGORY_BROWSABLE));
        Uri uri=out.getData();
        assertEquals("https",uri.getScheme());assertEquals(site,uri.getAuthority());
        assertEquals("/brandonRong/XTLink/issues/"+path,uri.getPath());
        assertEquals(Collections.singletonList("[XTLog] "+reason),uri.getQueryParameters("title"));
        assertEquals(Collections.singletonList("映渡 · X-T3\n\n~~~text\n"+log+"\n~~~"),uri.getQueryParameters("body"));
        assertEquals(2,uri.getQueryParameterNames().size());assertNull(uri.getFragment());
        assertTrue(uri.toString().length()<2000);
    }
    private static void toggle(View root,boolean wasEnabled){
        Switch record=(Switch)XtSmoke.texts(root).stream().filter(t->t instanceof Switch).findFirst().get();
        assertTrue(record.isClickable());
        assertEquals(wasEnabled,record.isChecked());
        record.performClick();
        ShadowLooper.idleMainLooper();
        assertEquals(!wasEnabled,record.isChecked());
    }
    @Test public void retentionPauseAndClearSurviveReopen(){
        setupFailure(23);
        try(ActivityController<FeedbackActivity> c=Robolectric.buildActivity(FeedbackActivity.class).setup()){
            FeedbackActivity a=c.get();View root=root(a);
            String log=preview(root);
            assertEquals(33,log.split("\n").length);
            assertFalse(log.contains(" OPEN"));
            EditText edit=a.findViewById(android.R.id.edit);char[] title=new char[60];Arrays.fill(title,'图');
            edit.setText(new String(title));assertEquals(48,edit.length());
            XtSmoke.press(root,"前往 GitCode 提交");
            assertIssue(a,"gitcode.com","create",edit.getText().toString(),log);
            toggle(root,true);
            XtSmoke.press(root,"清空");
            AlertDialog dialog=(AlertDialog)ShadowDialog.getLatestDialog();
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();ShadowLooper.idleMainLooper();
            assertEquals(log,preview(root));
            XtSmoke.press(root,"清空");
            ((AlertDialog)ShadowDialog.getLatestDialog()).getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            ShadowLooper.idleMainLooper();assertEquals("",preview(root));
            assertNull(a.findViewById(android.R.id.edit));
            assertNull(Shadows.shadowOf(a).getNextStartedActivity());
        }
        setupFailure(1);
        try(ActivityController<FeedbackActivity> c=Robolectric.buildActivity(FeedbackActivity.class).setup()){
            assertEquals("",preview(root(c.get())));
            toggle(root(c.get()),false);
        }
        setupFailure(1);
        try(ActivityController<FeedbackActivity> c=Robolectric.buildActivity(FeedbackActivity.class).setup()){
            assertTrue(preview(root(c.get())).contains("USB_MISSING"));
        }
    }
    @Test public void copyAndDocumentExportMatchEvenAfterCancelledPicker()throws Exception{
        setupFailure(1);
        try(ActivityController<FeedbackActivity> c=Robolectric.buildActivity(FeedbackActivity.class).setup()){
            FeedbackActivity a=c.get();View root=root(a);
            String report=preview(root);assertFalse(report.isEmpty());
            XtSmoke.press(root,"复制日志");
            assertEquals(report,a.getSystemService(ClipboardManager.class).getPrimaryClip().getItemAt(0).getText().toString());
            XtSmoke.press(root,"导出 TXT");
            ShadowActivity shadow=Shadows.shadowOf(a);
            Intent save=shadow.getNextStartedActivityForResult().intent;
            assertEquals(Intent.ACTION_CREATE_DOCUMENT,save.getAction());
            assertEquals("text/plain",save.getType());
            assertEquals("XTLink-2.1.txt",save.getStringExtra(Intent.EXTRA_TITLE));
            shadow.receiveResult(save,Activity.RESULT_CANCELED,null);ShadowLooper.idleMainLooper();
            XtSmoke.press(root,"导出 TXT");
            save=shadow.getNextStartedActivityForResult().intent;
            Uri dest=Uri.parse("content://test-documents/1234");
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            Shadows.shadowOf(a.getContentResolver()).registerOutputStream(dest,bytes);
            shadow.receiveResult(save,Activity.RESULT_OK,new Intent().setData(dest));
            for(int n=0;n<60 && bytes.size()==0;n++)XtSmoke.settle(20);
            assertEquals(report,bytes.toString("UTF-8"));
        }
    }
    @Test public void exceptionMessagesAndDeviceStringsAreNeverIncluded(){
        Application app=RuntimeEnvironment.getApplication();
        String secret="TEST-SERIAL-999 10:00:00:99:AA:BB /Pictures/DSCF0099.jpg";
        Thread.UncaughtExceptionHandler handler=Thread.getDefaultUncaughtExceptionHandler();
        // Invoke just the journal, never forward an artificial crash to Android.
        try{
            java.lang.reflect.Method get=Class.forName("cn.xtlink.camera.XTLink").getDeclaredMethod("log",Context.class);
            get.setAccessible(true);Object diag=get.invoke(null,app);
            Class<?> event=Class.forName("cn.xtlink.camera.Diagnostics$Event");
            java.lang.reflect.Method log=diag.getClass().getDeclaredMethod("problem",event,Throwable.class);
            log.setAccessible(true);
            Throwable test=new java.net.SocketTimeoutException(secret);
            test.setStackTrace(new StackTraceElement[]{
              new StackTraceElement("cn.xtlink.camera.Test",secret,secret,10),
              new StackTraceElement("cn.xtlink.camera.FujiWifi","open","FujiWifi.java",127)});
            Object failure=Arrays.stream(event.getEnumConstants()).filter(v->v.toString().equals("CAMERA_FAIL")).findFirst().get();
            for(int n=0;n<33;n++)log.invoke(diag,failure,test);
        }catch(ReflectiveOperationException failure){throw new AssertionError(failure);}
        assertSame(handler,Thread.getDefaultUncaughtExceptionHandler());
        try(ActivityController<FeedbackActivity> c=Robolectric.buildActivity(FeedbackActivity.class).setup()){
            FeedbackActivity a=c.get();String report=preview(root(a));
            assertTrue(report.contains("CAMERA_FAIL TIMEOUT FujiWifi#127"));
            assertFalse(report.contains("TEST-SERIAL"));assertFalse(report.contains("DSCF"));assertFalse(report.contains("AA:BB"));
            char[] chars=new char[48];Arrays.fill(chars,'测');
            ((EditText)a.findViewById(android.R.id.edit)).setText(new String(chars));
            XtSmoke.press(root(a),"前往 GitCode 提交");
            assertIssue(a,"gitcode.com","create",new String(chars),report);
            XtSmoke.press(root(a),"前往 GitHub 提交");
            assertIssue(a,"github.com","new",new String(chars),report);
        }
    }
}

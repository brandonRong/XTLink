package cn.xtlink.camera;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import android.net.Uri;
import android.provider.MediaStore;
import java.util.*;
import static cn.xtlink.camera.Diagnostics.Event.HISTORY_FAIL;

/** Local import receipts. No source path, camera handle, name, serial or thumbnail is stored. */
final class ImportStore extends SQLiteOpenHelper {
    private final ContentResolver resolver;
    private final Diagnostics diag;
    ImportStore(Context app,Diagnostics diag){
        super(app,"transfer-v1.db",null,1);
        resolver=app.getContentResolver();this.diag=diag;
    }
    @Override public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE imports (k TEXT PRIMARY KEY, source TEXT NOT NULL, done INTEGER NOT NULL, media TEXT, bytes INTEGER)");
        db.execSQL("CREATE INDEX remaining ON imports(done, source)");
    }
    @Override public void onUpgrade(SQLiteDatabase db,int from,int to){throw new IllegalStateException("unknown transfer schema");}

    // A single transaction before the first download, so even an abrupt Wi-Fi loss retains the rest.
    boolean enqueue(String source,List<Photo> files){
        try {
            SQLiteDatabase db=getWritableDatabase();
            db.beginTransaction();
            try(SQLiteStatement insert=db.compileStatement("INSERT OR IGNORE INTO imports(k,source,done) VALUES(?,?,0)")){
                insert.bindString(2,source);
                for(Photo p:files)if(p.key!=null){
                    insert.bindString(1,p.key);insert.executeInsert();
                }
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
            return true;
        }catch(SQLiteException failure){diag.problem(HISTORY_FAIL,failure);return false;}
    }
    // Record the exact media row before publishing. A restart between publish and commit can recover it.
    boolean receipt(Photo p,Uri uri,long size,boolean done){
        if(p.key==null)return true;
        ContentValues data=new ContentValues();
        data.put("media",uri.toString());data.put("bytes",size);data.put("done",done?1:0);
        try{return getWritableDatabase().update("imports",data,"k=?",new String[]{p.key})==1;}
        catch(SQLiteException failure){diag.problem(HISTORY_FAIL,failure);return false;}
    }

    /** On every new connection, a receipt is valid only if the app's exact media row still exists. */
    Uri saved(Photo p){
        if(p.key==null)return null;
        try {
            SQLiteDatabase db=getWritableDatabase();
            String value;long size;boolean done;
            try(Cursor c=db.rawQuery("SELECT media,bytes,done FROM imports WHERE k=?",new String[]{p.key})){
                if(!c.moveToFirst() || c.isNull(0))return null;
                value=c.getString(0);size=c.getLong(1);done=c.getInt(2)!=0;
            }
            Uri uri=Uri.parse(value);
            if(!"content".equals(uri.getScheme()) || !MediaStore.AUTHORITY.equals(uri.getAuthority()))return null;
            String[] columns={MediaStore.MediaColumns.SIZE,MediaStore.MediaColumns.IS_PENDING};
            try(Cursor file=resolver.query(uri,columns,null,null,null)){
                if(file==null)return null;
                if(file.moveToFirst() && file.getInt(1)==0 && size>0 && file.getLong(0)==size){
                    if(!done)receipt(p,uri,size,true);
                    return uri;
                }
            }
            if(done)db.delete("imports","k=? AND done=1",new String[]{p.key});
        }catch(RuntimeException unavailable){
            // An unavailable MediaStore must not make an unsaved photo disappear from the grid.
            diag.problem(HISTORY_FAIL,unavailable);
        }
        return null;
    }

    boolean hasReceipts(String source){
        try(Cursor c=getReadableDatabase().rawQuery("SELECT 1 FROM imports WHERE source=? AND media IS NOT NULL LIMIT 1",new String[]{source})){
            return c.moveToFirst();
        }catch(SQLiteException failure){diag.problem(HISTORY_FAIL,failure);return false;}
    }

    Set<String> pending(String source){
        Set<String> keys=new LinkedHashSet<>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT k FROM imports WHERE done=0 AND source=? ORDER BY rowid",new String[]{source})){
            while(c.moveToNext())keys.add(c.getString(0));
        }catch(SQLiteException failure){diag.problem(HISTORY_FAIL,failure);}
        return keys;
    }
    long count(boolean done){
        try{return android.database.DatabaseUtils.queryNumEntries(getReadableDatabase(),"imports",done?"done=1":"done=0",null);}
        catch(SQLiteException failure){diag.problem(HISTORY_FAIL,failure);return -1;}
    }
    boolean clear(boolean done){
        try{getWritableDatabase().delete("imports",done?"done=1":"done=0",null);return true;}
        catch(SQLiteException failure){diag.problem(HISTORY_FAIL,failure);return false;}
    }
}

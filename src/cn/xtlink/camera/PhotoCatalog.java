package cn.xtlink.camera;

import android.net.Uri;
import java.io.*;
import java.net.SocketException;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Camera metadata is fetched only for visible cells or an explicit user search. */
final class PhotoCatalog {
    final List<Photo> all;
    final String source;
    final ImportStore store;
    final Set<String> pending;
    final Map<Photo,Uri> saved=new ConcurrentHashMap<>();
    final Set<Photo> failed=ConcurrentHashMap.newKeySet();
    final Set<Photo> unsupported=ConcurrentHashMap.newKeySet();
    final Set<Photo> ready=ConcurrentHashMap.newKeySet();
    private final Camera camera;
    private final boolean hasReceipts;
    private final Map<String,Photo> identities=new HashMap<>();
    private final Set<Photo> ambiguous=ConcurrentHashMap.newKeySet();
    private final SimpleDateFormat dayFormat=new SimpleDateFormat("yyyy-MM-dd",Locale.CHINA);
    private final Map<Photo,String> days=new ConcurrentHashMap<>();
    private final Map<String,String> dates=new HashMap<>();
    private final Set<Photo> importedHere=new HashSet<>();

    PhotoCatalog(Camera camera,String source,List<Photo> all,ImportStore store){
        this.source=source;this.all=all;this.camera=camera;this.store=store;
        pending=store.pending(source);
        hasReceipts=store.hasReceipts(source);
    }

    // Calls that inspect or mutate an entry are serialized on the camera worker.
    boolean inspect(Photo p)throws IOException{
        if(ready.contains(p))return true;
        if(unsupported.contains(p))return false;
        if(p.name.isEmpty())camera.inspect(p);
        if(!Album.supported(p.name)){unsupported.add(p);failed.remove(p);return false;}
        p.identify(source+p.partition());
        if(p.key!=null){
            Photo other=identities.putIfAbsent(p.key,p);
            if(other!=null && other!=p){
                // Two files with indistinguishable metadata must never be restored automatically.
                ambiguous.add(p);ambiguous.add(other);
                if(!importedHere.contains(other))saved.remove(other);
                other.key=null;p.key=null;
            }
        }
        Uri local=hasReceipts?store.saved(p):null;
        if(local!=null)saved.put(p,local);
        String day=p.time>0?dayFormat.format(new Date(p.time)):"日期未知";
        days.put(p,dates.computeIfAbsent(day,k->k));
        failed.remove(p);ready.add(p);
        return true;
    }
    void imported(Photo p,Uri uri){importedHere.add(p);saved.put(p,uri);}
    boolean complete(){return ready.size()+unsupported.size()==all.size();}
    boolean matched(Photo p){return p.key!=null && pending.contains(p.key) && !saved.containsKey(p);}
    boolean uncertain(Photo p){return ambiguous.contains(p) || p.key==null;}
    String day(Photo p){return days.get(p);}

    interface Progress {boolean proceed(int completed,int total);}
    boolean scan(List<Photo> scope,Progress stop,Diagnostics log)throws IOException{
        boolean reported=false;
        int done=0;
        for(Photo p:scope){
            if(!stop.proceed(done++,scope.size()) || Thread.currentThread().isInterrupted())return false;
            try{inspect(p);}
            catch(SocketException | EOFException disconnected){throw disconnected;}
            catch(IOException | RuntimeException e){
                if(!reported){log.problem(Diagnostics.Event.CATALOG_FAIL,e);reported=true;}
                failed.add(p);
            }
        }
        return true;
    }

    static final class Filter {
        String day;
        int type; // 0 all, 1 JPEG, 2 RAF, 3 movie
        int minStars,slot;
        boolean protectedOnly;
        boolean fresh;
        Filter(){}
        Filter(Filter f){day=f.day;type=f.type;fresh=f.fresh;slot=f.slot;minStars=f.minStars;protectedOnly=f.protectedOnly;}
        boolean active(){return fresh || type!=0 || day!=null || slot!=0 || protectedOnly || minStars>0;}
        String label(){
            List<String> names=new ArrayList<>();
            if(day!=null)names.add(day);
            if(type!=0)names.add(type==1?"JPEG":type==2?"RAF":"视频");
            if(minStars>0)names.add(minStars+"★及以上");
            if(protectedOnly)names.add("机身保护");
            if(slot!=0)names.add("卡 "+slot);
            if(fresh)names.add("未保存");
            return String.join(" · ",names);
        }
    }
    boolean fits(Photo p,Filter f){
        if(unsupported.contains(p))return false;
        if(!f.active())return true;
        if(!ready.contains(p))return false;
        if(f.fresh && saved.containsKey(p))return false;
        if(f.day!=null && !f.day.equals(day(p)))return false;
        if(f.slot!=0 && p.slot!=f.slot || f.minStars>0 && p.stars<f.minStars ||
                f.protectedOnly && !p.protectedFile)return false;
        return f.type==0 || f.type==(Album.video(p.name)?3:Album.raw(p.name)?2:1);
    }
    Map<String,Integer> dates(Filter f){
        Map<String,Integer> groups=new TreeMap<>(Collections.reverseOrder());
        Filter any=new Filter(f);any.day=null;
        for(Photo p:all)if(ready.contains(p) && fits(p,any))groups.merge(day(p),1,Integer::sum);
        return groups;
    }
    List<Photo> resumeList(){
        // Restore the user's original order even if the camera has renumbered its entire catalog.
        Map<String,Photo> candidates=new HashMap<>();
        for(Photo p:all)if(matched(p))candidates.put(p.key,p);
        List<Photo> result=new ArrayList<>();
        for(String key:pending)if(candidates.containsKey(key))result.add(candidates.get(key));
        return result;
    }
}

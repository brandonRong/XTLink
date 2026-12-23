package cn.xtlink.camera;

import java.io.*;
import java.util.*;

/** Opt-in JPEG receiver. All access is serialized on the camera worker, including MediaStore writes. */
final class Watch {
    interface Observer {
        boolean cancelled();
        void status(String message);
        void saved();
    }
    private static final int WINDOW=64;
    private final Camera camera;
    private final String source;
    private final MainActivity a;
    private final ImportStore history;
    private final Observer ui;
    private final Set<String> seen=new HashSet<>();
    private Map<Integer,List<Photo>> previous;
    private boolean empty;
    private int queued,repeated;
    Watch(MainActivity a,MainActivity.Session session,Observer ui){
        this.a=a;camera=session.camera;source=session.sourceKey;
        history=((XTLink)a.getApplication()).imports;this.ui=ui;
    }
    private void check()throws InterruptedIOException{
        if(ui.cancelled() || Thread.currentThread().isInterrupted())throw new InterruptedIOException("已停止接收");
    }
    // Never use a PTP handle as a checkpoint. Some bodies insert new pictures at handle 1
    // and shift every older picture. Keep an overlap of verified JPEG identities per storage.
    private Map<Integer,List<Photo>> snapshot(List<Photo> list)throws IOException{
        Map<Integer,List<Photo>> groups=new LinkedHashMap<>();
        Map<Integer,Integer> checked=new HashMap<>();
        for(Photo p:list){
            check();
            int slot=p.slot!=0?p.slot:camera.slot();
            int n=checked.getOrDefault(slot,0);
            if(n>=WINDOW)continue;
            if(n>=3 && !(camera instanceof UsbCamera) && !(camera instanceof CardFolder)){
                List<Photo> known=groups.get(slot);
                if(known!=null && known.size()>=3 && (previous==null || covered(known,previous.get(slot))))break;
            }
            checked.put(slot,n+1);
            if(p.name.isEmpty())camera.inspect(p);
            if(!Album.jpeg(p.name))continue;
            p.identify(source+p.partition());
            if(p.key==null)throw new IOException("新片缺少拍摄时间，请从胶卷手动导入");
            List<Photo> photos=groups.computeIfAbsent(slot,k->new ArrayList<>());
            for(Photo other:photos)if(p.key.equals(other.key))
                throw new IOException("检测到同名且时间相同的文件，请手动选片");
            photos.add(p);
        }
        return groups;
    }
    private static boolean covered(List<Photo> recent,List<Photo> old){
        if(old==null || old.isEmpty())return false;
        int index=Math.min(1,old.size()-1);
        for(Photo p:recent)if(p.key.equals(old.get(index).key))return true;
        return false;
    }
    private static boolean overlaps(List<Photo> recent,List<Photo> old){
        if(old==null || old.isEmpty())return false;
        String head=old.get(0).key;
        for(Photo p:recent)if(head.equals(p.key))return true;
        return false;
    }
    void arm(List<Photo> files)throws IOException{
        if(camera.onCameraQueue())return;
        empty=files.isEmpty();
        previous=snapshot(files);
        if(!empty && previous.isEmpty())throw new IOException("最近的文件中没有可核对的 JPEG，请先拍一张 JPEG 再开启");
        for(List<Photo> sequence:previous.values())for(Photo p:sequence)seen.add(p.key);
    }
    static List<Photo> delta(List<Photo> old,List<Photo> now,boolean empty)throws IOException{
        List<Photo> result=new ArrayList<>();
        if(empty && now.size()>8)throw new IOException("新增文件过多，请核对存储卡后手动导入");
        if(!empty && (old==null || old.isEmpty() || !overlaps(now,old)))
            throw new IOException("找不到原来的最新照片，可能已换卡或重排。为避免误传，已暂停");
        if(empty)result.addAll(now);
        else{
            Photo first=old.get(0);
            int at=0;
            while(!first.key.equals(now.get(at).key)){
                Photo p=now.get(at++);
                if(p.time<first.time)throw new IOException("相机时间或顺序发生变化，请手动选片");
                result.add(p);
            }
            // A second matching entry guards against a replaced card sharing the first file.
            if(old.size()>1 && (at+1>=now.size() || !old.get(1).key.equals(now.get(at+1).key)))
                throw new IOException("存储卡目录已变化，已暂停自动接收");
        }
        Collections.reverse(result);
        return result;
    }
    /** A transfer queue is a distinct camera state. Never fall back to normal album contents. */
    int receive(List<Photo> files)throws IOException{
        check();
        if(camera.onCameraQueue()){
            if(files.isEmpty())return 0;
            if(files.size()!=1 || files.get(0).id!=1)throw new IOException("机身发送队列已改变");
            Photo p=files.get(0);
            camera.inspect(p);p.identify(source+p.partition());
            if(!Album.jpeg(p.name) || p.key==null)throw new IOException("只自动接收有拍摄时间的 JPEG");
            if(seen.contains(p.key)){
                if(++repeated>=3)throw new IOException("机身重复发送同一项。已跳过重复文件，请在相机上核对发送队列。");
                return 0;
            }
            repeated=0;
            if(queued>=999)throw new IOException("本次接收已达 999 张，请重新连接");
            int n=save(Collections.singletonList(p));queued+=n;return n;
        }
        if(previous==null)throw new IOException("需要先核对相机目录");
        Map<Integer,List<Photo>> latest=snapshot(files);
        if(!empty && !latest.keySet().equals(previous.keySet()))
            throw new IOException("卡槽或可用照片已变化，请手动核对");
        List<Photo> candidates=new ArrayList<>();
        for(Map.Entry<Integer,List<Photo>> e:latest.entrySet())
            candidates.addAll(delta(previous.get(e.getKey()),e.getValue(),empty));
        int n=save(candidates);
        previous=latest;empty=files.isEmpty();
        return n;
    }
    private int save(List<Photo> candidates)throws IOException{
        List<Photo> batch=new ArrayList<>();
        for(Photo p:candidates){
            check();
            if(!seen.contains(p.key) && history.saved(p)==null)batch.add(p);
            else seen.add(p.key);
        }
        if(batch.isEmpty())return 0;
        if(!history.enqueue(source,batch))throw new IOException("无法记录待传任务，已暂停");
        int n=0;
        for(Photo p:batch){
            check();ui.status("正在接收  "+(n+1)+" / "+batch.size());
            Album.Receipt result=Album.save(a.getContentResolver(),camera,p,null,history,bytes->check());
            seen.add(p.key);n++;ui.saved();
            if(p.smaller())a.diag.mark(Diagnostics.Event.SMALL_IMAGE);
            if(!result.recorded)throw new IOException("已保存，但导入记录写入失败，请核对相册");
        }
        return n;
    }
}

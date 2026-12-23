package cn.xtlink.camera;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;
import android.mtp.MtpConstants;
import android.mtp.MtpDevice;
import android.mtp.MtpObjectInfo;
import android.os.ParcelFileDescriptor;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** USB host, camera set to USB CARD READER. All device operations are read-only. */
public final class UsbCamera implements Camera {
    private static final int FUJI = 0x04cb, XT3 = 0x02dd;
    private final UsbManager manager;
    private final UsbDevice device;
    private final MtpDevice mtp;
    // Never close the native MTP session concurrently with a native read.
    private final ExecutorService io =
            Executors.newSingleThreadExecutor(r -> new Thread(r, "XTLink-USB"));
    private volatile boolean closed;

    public UsbCamera(UsbManager manager, UsbDevice device) {
        this.manager = manager;
        this.device = device;
        this.mtp = new MtpDevice(device);
    }

    public static UsbDevice find(UsbManager manager) {
        if (manager == null) return null;
        UsbDevice otherFuji = null;
        for (UsbDevice d : manager.getDeviceList().values()) {
            if (d.getVendorId() != FUJI) continue;
            if (d.getProductId() == XT3) return d;
            for (int i = 0; i < d.getInterfaceCount(); i++) {
                if (d.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_STILL_IMAGE)
                    otherFuji = d;
            }
        }
        return otherFuji;
    }

    @Override public void open(Status status) throws IOException {
        status.show("正在连接 USB 相机");
        try {
            await(submit(() -> {
                checkOpen();
                if (!manager.hasPermission(device)) throw new IOException("请先允许应用访问 USB 相机");
                UsbDeviceConnection connection = manager.openDevice(device);
                if (connection == null) throw new IOException("无法打开 USB，请检查数据线和 OTG 设置");
                // MtpDevice.open takes ownership of the connection even on failure.
                if (!mtp.open(connection))
                    throw new IOException("请切换到 USB 读卡器模式，关闭其他导入应用后重连");
                checkOpen();
                return null;
            }));
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    @Override public String source() {
        String serial=null;
        try{serial=device.getSerialNumber();}catch(SecurityException unavailable){/* Limited permission. */}
        return Photo.digest("usb:"+device.getProductId()+":"+serial);
    }

    @Override public List<Photo> list() throws IOException {
        return await(submit(() -> {
            int[] storageIds = mtp.getStorageIds();
            if (storageIds == null) throw new IOException("读取存储卡失败，请重新连接相机");
            if (storageIds.length == 0) throw new IOException("未找到存储卡，请检查相机卡槽");
            HashSet<Integer> seen = new HashSet<>();
            List<Photo> photos = new ArrayList<>();
            boolean enumerated = false;
            for (int index=0;index<storageIds.length;index++) {
                int storageId=storageIds[index],slot=index+1;
                checkOpen();
                // Zero format = all formats (also RAF), zero parent = all levels, not just root.
                int[] handles = mtp.getObjectHandles(storageId, 0, 0);
                int[] root = mtp.getObjectHandles(storageId, 0, -1);
                if (handles == null && root == null) continue; // Empty second slot.
                enumerated = true;
                // Some cameras only expose the DCIM folder to a whole-card request.
                if (root != null && root.length > 0 &&
                        (handles == null || handles.length <= root.length)) {
                    walkFolders(storageId, slot, root, seen, photos);
                    continue;
                }
                if (handles == null) continue;
                for (int i = handles.length - 1; i >= 0; --i) {
                    int h = handles[i];
                    if (h != 0 && h != -1 && seen.add(h)){Photo p=new Photo(h);p.slot=slot;p.storage=storageId;photos.add(p);}
                }
            }
            if (!enumerated) throw new IOException("无法读取相机目录，请检查 USB 读卡器模式");
            return photos;
        }));
    }

    private void walkFolders(int storageId, int slot, int[] root, HashSet<Integer> seen,
                             List<Photo> photos) throws IOException {
        ArrayDeque<int[]> pending = new ArrayDeque<>();
        pending.add(root);
        while (!pending.isEmpty()) {
            int[] entries = pending.removeFirst();
            for (int i = entries.length - 1; i >= 0; i--) {
                checkOpen();
                int id = entries[i];
                if (id == 0 || id == -1 || !seen.add(id)) continue;
                MtpObjectInfo info = mtp.getObjectInfo(id);
                if (info == null) throw new IOException("USB 目录读取中断，请检查相机连接");
                if (info.getFormat() == MtpConstants.FORMAT_ASSOCIATION) {
                    int[] children = mtp.getObjectHandles(storageId, 0, id);
                    if (children == null) throw new IOException("无法读取 USB 子目录，请重新连接");
                    pending.add(children);
                } else {
                    Photo p = new Photo(id);
                    p.slot=slot;fill(p, info);
                    photos.add(p);
                }
            }
        }
    }

    @Override public void inspect(Photo p) throws IOException {
        if (!p.name.isEmpty()) return;
        MtpObjectInfo info = await(submit(() -> mtp.getObjectInfo(p.id)));
        if (info == null) throw new IOException("USB 文件信息读取失败，请检查相机连接");
        fill(p, info);
    }

    private static void fill(Photo p, MtpObjectInfo info) {
        p.format = info.getFormat();
        p.protectedFile=info.getProtectionStatus()==1;
        p.storage=info.getStorageId();
        p.folder=info.getParent();
        p.width=info.getImagePixWidth();
        p.height=info.getImagePixHeight();
        long length = info.getCompressedSizeLong();
        p.size = length == 0xffffffffL ? 0 : length;
        p.time = info.getDateCreated() > 0 ? info.getDateCreated() : info.getDateModified();
        String name = info.getName();
        if (name == null || name.isEmpty()) {
            name = "XT3_" + Integer.toUnsignedString(p.id);
            if (p.format == MtpConstants.FORMAT_EXIF_JPEG) name += ".JPG";
        }
        p.name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
    }

    @Override public byte[] thumbnail(Photo p) throws IOException {
        if (p.format == MtpConstants.FORMAT_ASSOCIATION) return null;
        return await(submit(() -> mtp.getThumbnail(p.id)));
    }

    private void verify(Photo original)throws IOException{
        MtpObjectInfo info=mtp.getObjectInfo(original.id);
        if(info==null)throw new IOException("USB 文件已不可用，请刷新胶卷");
        Photo current=new Photo(original.id);fill(current,info);
        if(!current.name.equals(original.name) || current.time!=original.time ||
                current.storage!=original.storage || current.folder!=original.folder ||
                current.format!=original.format || (current.size>0 && original.size>0 && current.size!=original.size))
            throw new IOException("USB 文件已变化，请刷新胶卷");
    }
    @Override public byte[] header(Photo p,int maximum)throws IOException {
        return await(submit(()->{
            verify(p);
            int ask=(int)(p.size>0?Math.min(maximum,p.size):maximum);
            byte[] buffer=new byte[ask];
            int at=0;
            byte[] part=buffer;
            while(at<ask){
                checkOpen();
                long n=mtp.getPartialObject(p.id,at,ask-at,part);
                if(n==0)break;
                if(n<0 || n>ask-at)throw new IOException("USB 文件头长度异常");
                if(at!=0)System.arraycopy(part,0,buffer,at,(int)n);
                at+=(int)n;
                if(at<ask && part==buffer)part=new byte[ask-at];
            }
            return at==0?null:at==ask?buffer:java.util.Arrays.copyOf(buffer,at);
        }));
    }

    @Override public void download(Photo p, OutputStream out) throws IOException {
        if (p.format == MtpConstants.FORMAT_ASSOCIATION) throw new IOException("不能导入文件夹");
        // The driver streams a single GetObject into a pipe, even for large RAW files.
        // This avoids both a full-size byte array and a second copy on local storage.
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pipe[0])) {
            Future<Boolean> transfer;
            try {
                transfer = submit(() -> {
                    try (ParcelFileDescriptor writer = pipe[1]) {
                        checkOpen();
                        verify(p);
                        return mtp.importFile(p.id, writer);
                    }
                });
            } catch (IOException | RuntimeException e) {
                pipe[1].close();
                throw e;
            }
            byte[] buffer = new byte[256 * 1024];
            long total = 0;
            int n;
            while ((n = in.read(buffer)) != -1) {
                checkOpen();
                total += n;
                if (p.size > 0 && total > p.size) throw new IOException("USB 文件超过预期大小");
                out.write(buffer, 0, n);
            }
            checkOpen();
            boolean complete=await(transfer);
            // A few Android MTP implementations require a seekable file descriptor. Only fall
            // back if the driver has delivered zero bytes. Never append a restarted object.
            if(total==0 && p.size>0){
                readBlocks(p,out);return;
            }
            if (!complete || total == 0 || (p.size > 0 && total != p.size))
                throw new IOException("USB 传输不完整，请检查数据线并重新导入");
            p.size = total;
        }
    }

    private void readBlocks(Photo p,OutputStream out)throws IOException{
        byte[] data=new byte[1024*1024];
        long offset=0;
        while(offset<p.size){
            checkOpen();
            long pos=offset,ask=Math.min(data.length,p.size-pos);
            long got=await(submit(()->{
                if(pos==0)verify(p);
                return p.size>0xffffffffL?mtp.getPartialObject64(p.id,pos,ask,data):
                        mtp.getPartialObject(p.id,pos,ask,data);
            }));
            if(got<=0 || got>ask)throw new IOException("USB 未提供完整分块，大文件可改用读卡器");
            checkOpen();out.write(data,0,(int)got);offset+=got;
        }
    }

    private void checkOpen() throws InterruptedIOException {
        if (closed || Thread.currentThread().isInterrupted())
            throw new InterruptedIOException("USB 传输已取消");
    }

    private synchronized <T> Future<T> submit(Callable<T> action) throws IOException {
        checkOpen();
        return io.submit(action);
    }

    private static <T> T await(Future<T> job) throws IOException {
        try {
            return job.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("USB 传输已取消");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException) throw (IOException) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new IOException("读取 USB 设备失败，请重新连接", cause);
        }
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        io.execute(mtp::close);
        io.shutdown();
    }
}

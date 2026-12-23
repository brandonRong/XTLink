package cn.xtlink.camera;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import javax.net.SocketFactory;

/**
 * Fujifilm Wireless Communication and Bluetooth-initiated Wi-Fi albums.
 * Wire references: petabyt/libfuji (src/fujiptp.h, src/fuji.c), ISO 15740,
 * and maam00/fujikit docs/FUJIFILM-PROTOCOL.md sections 5.3-5.6.
 * Independent album and explicit live-view operations. No deletion or file editing.
 */
public final class FujiWifi implements Camera {
    private static final int OPEN = 0x1002, CLOSE = 0x1003, INFO = 0x1008, THUMB = 0x100a;
    private static final int GET = 0x1015, SET = 0x1016, PARTIAL = 0x101b;
    private static final int EVENTS = 0xd212, COUNT = 0xd222, TRUE_SIZE = 0xd227;
    private static final int STATE = 0xdf00, CLIENT = 0xdf01, REMOTE_VER = 0xdf24, VIEW_VER = 0xdf25;
    private static final int XAPP_VER = 0xdf28, RESIZE = 0xd226, IMPORT_COUNT = 0xd620, HANDLES = 0xd621;
    private static final int MAX_PHOTOS = 200000;
    private static final int CHUNK = 1024 * 1024;
    private static final int OK = 0x2001, BUSY = 0x2019;
    private static final byte[] EMPTY = new byte[0];

    private final Socket command;
    private final SocketFactory wifi;
    private final boolean xappHandoff;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ReentrantLock serial = new ReentrantLock();
    private volatile Socket events, view;
    private DataInputStream input;
    private OutputStream output;
    private int nextId = 1, state = -1, count = -1, lastInspected;
    private int[] importHandles;
    private int cardSlot,remoteVersion=-1;
    private boolean queued;
    @Override public int slot(){return cardSlot;}
    @Override public boolean onCameraQueue(){return queued;}
    boolean supportsLive(){return !queued && remoteVersion>=0 && (importHandles!=null || view!=null);}
    boolean switchable(){return !queued && (cardSlot==1 || cardSlot==2);}
    private String source;
    @Override public String source(){return source;}
    private boolean session;
    private byte[] chunk;

    public FujiWifi(Socket socket, SocketFactory networkFactory) {
        this(socket, networkFactory, false);
    }

    /** Pass true for a Wi-Fi handoff from the XApp BLE profile only. */
    public FujiWifi(Socket socket, SocketFactory networkFactory, boolean fromBle) {
        command = socket;
        wifi = networkFactory;
        this.xappHandoff = fromBle;
    }

    public FujiWifi(Socket socket) { this(socket, SocketFactory.getDefault()); }

    private void begin() throws SocketException {
        serial.lock();
        if (closed.get()) {
            serial.unlock();
            throw new SocketException("相机连接已断开");
        }
    }

    private static ByteBuffer le(int length) {
        return ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static ByteBuffer read(byte[] data) {
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static void pause(int millis) throws IOException {
        try { Thread.sleep(millis); }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SocketException("连接已取消");
        }
    }

    private void handshake() throws IOException {
        // Fixed-length vendor init packet. UTF-16LE device name starts at byte 28.
        byte[] hello = le(82).putInt(82).putInt(1).putInt(0x8f53e4f2)
                .putInt(0x5d48a5ad).putInt(0x0b7fb287).putInt(0xd0ded5d3).putInt(0)
                .put("XT Link".getBytes(StandardCharsets.UTF_16LE)).array();
        for (int attempt = 0; ; attempt++) {
            output.write(hello);
            int length = Integer.reverseBytes(input.readInt());
            int kind = Integer.reverseBytes(input.readInt());
            if (length < 8 || length > 4096) throw new SocketException("未收到富士相机握手，请检查 Wi-Fi");
            byte[] rest = new byte[length - 8];
            input.readFully(rest);
            if (kind == 2 && length >= 28) {
                // Exclude the session number. The camera may supply an empty identifier.
                source=Photo.digest("wifi:"+Arrays.toString(Arrays.copyOfRange(rest,4,20)));
                return;
            }
            int why = rest.length >= 4 ? read(rest).getInt() : -1;
            if (kind != 5 || why != BUSY || attempt >= 4)
                throw new SocketException("相机未同意连接，请在机身上选择 XT Link 后重试");
            pause(500);
        }
    }

    @Override public void open(Status status) throws IOException {
        begin();
        try {
            command.setTcpNoDelay(true);
            command.setSoTimeout(35000);
            input = new DataInputStream(new BufferedInputStream(command.getInputStream(), 32768));
            output = command.getOutputStream();
            status.show("请在相机上确认 XT Link 连接");
            handshake();
            // Opening a session too soon after the ACK can leave the camera silent.
            pause(60);
            try { request(OPEN, 1); }
            catch (Refused e) { if (e.code != 0x201e) throw e; }
            session = true;
            long start = System.nanoTime();
            poll();
            while (state < 1) {
                if (System.nanoTime() - start > 35000000000L)
                    throw new SocketException("等待相机确认超时，请重新打开无线通信");
                pause(150);
                poll();
            }
            if(state==1){
                // In multiple-transfer mode the current selection is always exposed as handle 1.
                // Never reinterpret this as a full-card listing or acknowledge a file by deleting it.
                set16(CLIENT,1);queued=true;command.setSoTimeout(15000);
                status.show("机身已选择发送照片，请核对后接收");
                return;
            }
            if(state==3)throw new IOException("请退出电脑自动保存，在相机上打开「无线通信」");

            boolean extended = xappHandoff && (state == 2 || state == 6 || state == 20);
            int remote = -1;
            if (state == 6 || extended) {
                optionalNumber(VIEW_VER);
                remote = optionalNumber(REMOTE_VER);
                remoteVersion=remote;
            }
            // The BLE advertisement identifies the profile. RemoteVersion alone
            // does not prove which gallery protocol a firmware revision accepts.
            if (extended && selectExtended()) {
                poll();
                status.show("正在读取相机照片目录");
                command.setSoTimeout(15000);
                importHandles = readImportHandles();
                return;
            }
            if (state == 6) {
                set16(CLIENT, 5);
                poll();
                command.setSoTimeout(15000);
                status.show("正在打开相机相册");
                queryCard();
                if (remote >= 0) {
                    set32(REMOTE_VER, 0x2000c);
                    prepareRemote();
                }
                enterGallery();
            } else if (state == 2) {
                set16(CLIENT, 2);
                poll();
                command.setSoTimeout(15000);
                int version = optionalNumber(0xdf22);
                if (version >= 0) set32(0xdf22, version);
            } else if (state != 11) {
                throw new IOException("相机模式 " + state + " 不支持直连，请在相机上打开「无线通信」");
            }
            command.setSoTimeout(15000);
            if (count < 0) poll();
            if (count < 0) count = optionalNumber(COUNT);
            if (count < 0) throw new IOException("未读取到照片数量，请检查当前存储卡");
        } catch (SocketTimeoutException e) {
            throw new SocketException("握手超时，请重新打开无线通信并在相机上确认");
        } finally { serial.unlock(); }
    }

    private void queryCard() throws IOException {
        // Some firmware rejects the optional slot query despite allowing browsing.
        try {
            int value=optionalNumber(0xd244);
            if(value==1 || value==2)cardSlot=value;
        }
        catch (Refused unsupportedCardQuery) { /* keep the card chosen on the body */ }
    }

    private boolean selectExtended() throws IOException {
        try {
            set16(CLIENT, 20);
            return true;
        } catch (Refused e) {
            if ((state == 6 || state == 2) && (e.unsupported() || e.code == 0x201c || e.code == 0x201d))
                return false;
            throw e;
        }
    }

    // Older gallery versions omit some of the preview/date queries. A real
    // transport failure or permission denial must still terminate the attempt.
    private byte[] optionalRead(int op, int... params) throws IOException {
        try { return request(op, params); }
        catch (Refused e) {
            if (e.unsupported()) return EMPTY;
            throw e;
        }
    }

    private int[] readImportHandles() throws IOException {
        byte[] version = optionalRead(GET, XAPP_VER);
        if (version.length != 0) {
            if (version.length != 4) throw new IOException("相机相册版本数据不完整");
            set32(XAPP_VER, read(version).getInt());
        }
        return readCard();
    }

    private int[] readCard()throws IOException{
        set16(RESIZE, 0);
        set16(TRUE_SIZE, 0);
        if (state != 2) queryCard();
        // Ask for the current preview and import filters before requesting
        // the per-card list. No filter, active card or image is modified.
        try {
            optionalRead(0x9054, 0x10000001);
            optionalRead(0x9055, 0x10000001);
        } catch (Refused e) {
            if (e.code == 0x2013) return new int[0]; // no card in active slot
            if (e.code != 0x2009 && e.code != 0x2010) throw e;
        }
        optionalRead(0x9050);
        optionalRead(GET, 0xd22b);
        optionalRead(0x9053, 0, 30000);
        return handles();
    }

    private int[] handles()throws IOException{
        int reported = optionalNumber(IMPORT_COUNT);
        byte[] list = optionalRead(GET, HANDLES);
        // A gallery count is not a handle range. Keep gaps left by deleted photos.
        if (list.length == 0 || (list.length == 4 && read(list).getInt() == 0 &&
                (reported > 0 || (reported < 0 && count > 0)))) {
            list = request(0x1007, -1, 0, 0);
        }
        if (list.length < 4) throw new IOException("相机未返回照片目录，请重连");
        ByteBuffer b = read(list);
        int n = b.getInt();
        if (n < 0 || n > MAX_PHOTOS || b.remaining() != n * 4)
            throw new IOException("照片目录不完整，请重新连接");
        int[] handles = new int[n];
        // Handle values are unsigned. Ordering by descending value puts the
        // newest images first on cameras that return a chronological array.
        for (int i = 0; i < n; ++i) handles[i] = b.getInt() ^ Integer.MIN_VALUE;
        Arrays.sort(handles);
        for (int i = n - 1; i >= 0; --i) {
            int handle = handles[i] ^ Integer.MIN_VALUE;
            if (handle == 0 || handle == -1 || (i + 1 < n && handles[i + 1] == handle))
                throw new IOException("相机照片编号异常，请重连");
            handles[i] = handle;
        }
        return handles;
    }

    // Older remote-capable bodies first negotiate two auxiliary channels.
    // 101C/1018 enter and leave live view. Neither is the 100E shutter command.
    private void prepareRemote() throws IOException {
        try { request(0x902b); }
        catch (Refused e) { if (!e.unsupported()) throw e; }
        try { request(0x101c, 0, 0); }
        catch (Refused e) { if (e.unsupported()) return; throw e; }
        int openId = nextId - 1;
        poll();
        pause(60);
        events = wifi.createSocket();
        connectAuxiliary(events, 55741);
        view = wifi.createSocket();
        connectAuxiliary(view, 55742);
        poll();
        request(0x1018, openId);
    }

    private void connectAuxiliary(Socket s, int port) throws IOException {
        if (closed.get()) {
            s.close();
            throw new SocketException("已取消连接");
        }
        s.connect(new InetSocketAddress(command.getInetAddress(), port), 3000);
    }

    private final LiveView.Exposure exposure=new LiveView.Exposure();
    private volatile LiveView live;
    private int captureSession=-1;
    private volatile int[] sensitivity=new int[0];
    int[] availableIso(){return sensitivity.clone();}
    void setIso(int value)throws IOException{
        begin();
        try{
            requireLive();
            for(int supported:sensitivity)if(supported==value){set32(0xd02a,value);return;}
            throw new IOException("机身未提供这个 ISO");
        }finally{serial.unlock();}
    }
    private boolean locked;

    LiveView startLive()throws IOException{
        begin();
        try{
            if(!supportsLive() || live!=null || captureSession>=0)throw new IOException("当前连接不支持取景，请在相机上打开「无线通信」后重连");
            int stale=view==null?0:view.getInputStream().available();
            set16(STATE,6);
            // Legacy Camera Remote retains the two sockets negotiated on entry. An XApp album
            // negotiates the extended capture version before opening its sockets for the first time.
            if(importHandles!=null){
                set16(CLIENT,22);
                int version=optionalNumber(0xdf2a);
                if(version>=0)set32(0xdf2a,version);
            }else{
                poll();set16(CLIENT,5);
                if(optionalNumber(REMOTE_VER)<0)throw new IOException("相机未提供遥控版本");
                set32(REMOTE_VER,0x2000c);poll();
            }
            sensitivity=LiveView.sensitivity(optionalRead(0x902b));
            request(0x101c,0,0);captureSession=nextId-1;
            poll();pause(60);
            if(view==null){
                events=wifi.createSocket();connectAuxiliary(events,55741);
                view=wifi.createSocket();connectAuxiliary(view,55742);
            }
            live=new LiveView(view,events,stale);
            return live;
        }finally{serial.unlock();}
    }
    private void requireLive()throws IOException{
        if(live==null || captureSession<0)throw new IOException("请先打开实时取景");
    }
    String statusLive()throws IOException{
        begin();try{requireLive();poll();return exposure.label();}finally{serial.unlock();}
    }
    // Coordinates are one-based, packed as row, column, 02, 03 on the older remote protocol.
    // A successful response acknowledges the command, not a guarantee of optical focus.
    void focus(int x,int y)throws IOException{
        if(x<1 || x>13 || y<1 || y>7)throw new IllegalArgumentException("焦点超出取景范围");
        begin();
        try{requireLive();request(0x9026,0x03020000|(x<<8)|y);locked=true;}
        finally{serial.unlock();}
    }
    void unlockFocus()throws IOException{
        begin();try{requireLive();request(0x9027);locked=false;}finally{serial.unlock();}
    }
    enum Control {
        SPEED(0x902c),APERTURE(0x902d),COMPENSATION(0x902e);
        final int op;
        Control(int op){this.op=op;}
    }
    void adjust(Control control,boolean up)throws IOException{
        begin();try{requireLive();request(control.op,up?1:0);}finally{serial.unlock();}
    }
    void shutter()throws IOException{
        begin();
        try{requireLive();request(0x100e,0,0);}
        finally{serial.unlock();}
    }
    List<Photo> endLive()throws IOException{
        begin();
        try{
            requireLive();live.stop();live=null;
            if(locked){
                try{request(0x9027);}catch(Refused ignored){/* release may already have happened */}
                locked=false;
            }
            poll();request(0x1018,captureSession);captureSession=-1;
            lastInspected=0;count=-1;
            if(importHandles==null){
                enterGallery();
                if(count<0)count=optionalNumber(COUNT);
            }else{
                set16(STATE,6);poll();poll();set16(CLIENT,20);poll();
                importHandles=readCard();
            }
            return list();
        }finally{serial.unlock();}
    }

    private void enterGallery() throws IOException {
        poll();
        set16(STATE, 6);
        // Fujifilm sends state confirmation and refreshed properties on separate reads.
        poll();
        poll();
        set16(CLIENT, 11);
        poll();
        if (optionalNumber(VIEW_VER) >= 0) set32(VIEW_VER, 5);
        poll();
    }

    private void poll() throws IOException {
        byte[] data = request(GET, EVENTS);
        if (data.length == 0) return;
        ByteBuffer b = read(data);
        if (b.remaining() < 2) throw new IOException("相机状态数据过短");
        int n = b.getShort() & 65535;
        if (n > b.remaining() / 6) throw new IOException("相机状态数据不完整");
        for (int i = 0; i < n; ++i) {
            int property = b.getShort() & 65535, value = b.getInt();
            if (property == STATE) state = value;
            if (property == COUNT) count = value;
            exposure.change(property,value);
        }
    }

    public void keepAlive() throws IOException {
        if (!serial.tryLock()) return;
        try { if (!closed.get() && session) poll(); }
        finally { serial.unlock(); }
    }

    @Override public List<Photo> refresh()throws IOException{
        begin();
        try{
            poll();lastInspected=0;
            if(queued){
                if(state!=1)return new ArrayList<>();
            }else if(importHandles!=null){
                if(cardSlot!=0){
                    int old=cardSlot;queryCard();
                    if(old!=cardSlot)throw new IOException("回放卡槽已变化，请重新连接");
                }
                importHandles=handles();
            }else{
                int current=optionalNumber(COUNT);
                if(current>=0)count=current;
            }
            return list();
        }finally{serial.unlock();}
    }
    List<Photo> switchSlot(int to)throws IOException{
        begin();
        try{
            if(!switchable() || to<1 || to>2)throw new IOException("当前模式不能切换卡槽");
            if(to==cardSlot)return list();
            // This is the viewing slot property. Never change the recording-slot setting.
            exchange(SET,new byte[]{(byte)to},new int[]{0xd244},null);
            lastInspected=0;count=-1;
            poll();
            int actual=optionalNumber(0xd244);
            if(actual!=to)throw new IOException("相机未确认目标卡槽，请在机身回放菜单中选卡后重新连接");
            cardSlot=actual;
            if(importHandles!=null)importHandles=readCard();
            else{
                poll();
                if(count<0)count=optionalNumber(COUNT);
            }
            if(cardSlot!=to)throw new IOException("机身回放卡槽发生变化，请重新连接");
            return list();
        }finally{serial.unlock();}
    }
    @Override public List<Photo> list() throws IOException {
        begin();
        try {
            if(queued){
                List<Photo> next=new ArrayList<>();
                if(state==1)next.add(new Photo(1));
                return next;
            }
            if (importHandles != null) {
                List<Photo> result = new ArrayList<>(importHandles.length);
                for (int i = importHandles.length - 1; i >= 0; --i) result.add(new Photo(importHandles[i]));
                return result;
            }
            // In manual Wi-Fi mode, the active card is a 1-based view, newest first.
            if (count < 0 || count > MAX_PHOTOS) throw new IOException("照片数量异常，请重新连接");
            List<Photo> result = new ArrayList<>(count);
            for (int i = 1; i <= count; ++i) result.add(new Photo(i));
            return result;
        } finally { serial.unlock(); }
    }

    @Override public void inspect(Photo photo) throws IOException {
        begin();
        try { info(photo, false); }
        finally { serial.unlock(); }
    }

    private void info(Photo p, boolean realSize) throws IOException {
        ByteBuffer b = read(request(INFO, p.id));
        if (b.remaining() < 53) throw new IOException("相机照片信息不完整");
        int format = b.getShort(4) & 65535;
        long size = b.getInt(8) & 0xffffffffL;
        b.position(52);
        String name = ptpString(b);
        if (name.isEmpty() || ".".equals(name) || "..".equals(name) ||
                name.contains("/") || name.contains("\\") || name.indexOf(0) >= 0)
            throw new IOException("相机文件名无效");
        if (!p.name.isEmpty() && !p.name.equals(name)) throw new IOException("存储卡内容有变，请重新连接");
        long time = 0;
        if (b.hasRemaining()) {
            String date = ptpString(b);
            if (date.length() >= 15) {
                SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US);
                fmt.setLenient(false);
                try { time = fmt.parse(date.substring(0, 15)).getTime(); }
                catch (ParseException ignored) { /* non-date placeholders exist on some cameras */ }
            }
        }
        int storage=b.getInt(0);
        if (!p.name.isEmpty() && (p.format!=format || p.storage!=storage ||
                (p.time>0 && p.time!=time))) throw new IOException("同一编号的照片已经变化，请重新连接");
        if(!p.name.isEmpty() && (p.slot!=cardSlot || p.folder!=b.getInt(38) ||
                !realSize && (p.width!=b.getInt(26) || p.height!=b.getInt(30))))
            throw new IOException("相机目录已变化，请刷新或重连");
        p.protectedFile=(b.getShort(6)&65535)==1;
        if(p.name.isEmpty()){
            p.slot=cardSlot;p.wireless=true;
            p.storage=storage;
            p.folder=b.getInt(38);
            p.width=b.getInt(26);
            p.height=b.getInt(30);
            p.format=format;
            p.time=time;
        }
        // The gallery may return an arbitrary placeholder until D227 is enabled.
        if (realSize) p.size = size == 0xffffffffL ? 0 : size;
        p.name = name;
        lastInspected = p.id;
    }

    private static String ptpString(ByteBuffer b) throws IOException {
        int bytes = 2 * (b.get() & 255);
        if (bytes > b.remaining()) throw new IOException("相机文件名或日期不完整");
        int offset = b.position();
        b.position(offset + bytes);
        if (bytes >= 2 && b.getShort(b.position() - 2) == 0) bytes -= 2;
        return new String(b.array(), offset, bytes, StandardCharsets.UTF_16LE);
    }

    @Override public byte[] thumbnail(Photo p) throws IOException {
        begin();
        try {
            // Some bodies do not answer GetThumb unless their last ObjectInfo matched.
            if (lastInspected != p.id) info(p, false);
            byte[] data = request(THUMB, p.id);
            return data.length == 0 ? null : data;
        } catch (Refused e) {
            if (e.code == 0x2010 || e.unsupported()) return null;
            throw e;
        } finally { serial.unlock(); }
    }

    @Override public byte[] header(Photo p,int maximum)throws IOException{
        if(queued || maximum<=0 || maximum>CHUNK)return null;
        java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream(maximum);
        readFile(p,bytes,maximum);
        return bytes.toByteArray();
    }

    @Override public void download(Photo p,OutputStream out)throws IOException{
        readFile(p,out,Long.MAX_VALUE);
    }

    private void readFile(Photo p,OutputStream out,long maxBytes)throws IOException{
        begin();
        try{
            poll();
            String lower=p.name.toLowerCase(Locale.ROOT);
            // A resized preview may omit MakerNotes. Get the original for rating reads too.
            boolean original=importHandles!=null && (lower.endsWith(".jpg") || lower.endsWith(".jpeg"));
            if(original)set16(RESIZE,2);
            try{
                set16(TRUE_SIZE,1);
                try{
                    info(p,true);
                    if(p.size<=0)throw new IOException("相机未报告实际文件大小，大视频请用读卡器");
                    if(chunk==null)chunk=new byte[CHUNK];
                    long limit=Math.min(p.size,maxBytes);
                    long offset=0;
                    while(offset<limit){
                        int ask=(int)Math.min(CHUNK,limit-offset);
                        int n=exchange(PARTIAL,null,new int[]{p.id,(int)offset,ask},chunk).length;
                        if(n<=0 || n>ask)throw new IOException("相机传输数据长度不符");
                        out.write(chunk,0,n);offset+=n;
                    }
                }finally{
                    if(!closed.get() && !command.isClosed()){
                        if(importHandles==null)poll();
                        set16(TRUE_SIZE,0);
                    }
                }
            }finally{
                if(original && !closed.get() && !command.isClosed())set16(RESIZE,0);
            }
        }finally{serial.unlock();}
    }

    private int optionalNumber(int property) throws IOException {
        try {
            byte[] value = request(GET, property);
            switch (value.length) {
                case 0: return -1;
                case 1: return value[0] & 255;
                case 2: return read(value).getShort() & 65535;
                case 4: return read(value).getInt();
                default: throw new IOException("相机属性长度异常");
            }
        } catch (Refused e) {
            if (e.unsupported()) return -1;
            throw e;
        }
    }

    private void set16(int property, int value) throws IOException {
        exchange(SET, le(2).putShort((short)value).array(), new int[]{property}, null);
    }

    private void set32(int property, int value) throws IOException {
        exchange(SET, le(4).putInt(value).array(), new int[]{property}, null);
    }

    private byte[] request(int op, int... params) throws IOException {
        return exchange(op, null, params, null).data;
    }

    // A command's property number is useful for diagnosis. Never record handles,
    // offsets, coordinates, camera strings, or the value being set.
    private static String diagnosticOp(int op,int[] args){
        return op==GET || op==SET ? String.format(Locale.ROOT,"PTP%04X.%04X",op,args[0]) :
                String.format(Locale.ROOT,"PTP%04X",op);
    }

    static final class LinkFailure extends SocketException {
        final String label;
        LinkFailure(int op,int[] args,IOException cause){
            super(String.format(Locale.US,"%s（指令 %04X），请重新连接",
                    cause instanceof SocketTimeoutException?"相机响应超时":
                    cause instanceof EOFException?"相机已断开":"相机连接异常",op));
            initCause(cause);
            label=diagnosticOp(op,args)+(cause instanceof SocketTimeoutException?"/TIMEOUT":
                    cause instanceof EOFException?"/EOF":"/SOCKET");
        }
    }

    static final class Refused extends IOException {
        final String label;
        final int code;
        Refused(int op, int[] args, int code) {
            super(String.format(Locale.US, "相机返回 %04X（指令 %04X%s）", code, op,
                    op == GET || op == SET ? String.format(Locale.US, " %04X", args[0]) : ""));
            this.code = code;
            label=diagnosticOp(op,args)+String.format(Locale.ROOT,"/%04X",code);
        }
        boolean unsupported() { return code == 0x2005 || code == 0x200a; }
    }

    private static final class Reply {
        byte[] data = EMPTY;
        int length;
    }

    // After init the stream carries little-endian USB PTP containers, not regular PTP/IP.
    private Reply exchange(int op, byte[] value, int[] params, byte[] target) throws IOException {
        for (int attempt = 0; ; ++attempt) {
            if (closed.get() && op != CLOSE && op!=0x1018 && op!=0x9027) throw new SocketException("连接已关闭");
            int id = nextId++;
            int length = 12 + 4 * params.length;
            ByteBuffer send = le(length + (value == null ? 0 : 12 + value.length));
            send.putInt(length).putShort((short)1).putShort((short)op).putInt(id);
            for (int arg : params) send.putInt(arg);
            if (value != null) {
                send.putInt(12 + value.length).putShort((short)2).putShort((short)op).putInt(id).put(value);
            }
            try {
                output.write(send.array());
                return response(op, id, params, target);
            } catch (Refused e) {
                // A retry could fire the shutter twice or add a second exposure step.
                if (op==0x100e || (op>=0x9026 && op<=0x902e && op!=0x902b) ||
                        e.code != BUSY || attempt >= 4) throw e;
                pause(120);
            } catch (IOException e) {
                releaseSockets();
                throw new LinkFailure(op,params,e);
            }
        }
    }

    private Reply response(int op, int id, int[] params, byte[] target) throws IOException {
        Reply reply = new Reply();
        for (int index = 0; index < 2; ++index) {
            int length = Integer.reverseBytes(input.readInt());
            if (length == 8 && input.readInt() == -1) throw new EOFException();
            if (length < 12) throw new IOException("PTP 包长度无效");
            int kind = Short.reverseBytes(input.readShort()) & 65535;
            int code = Short.reverseBytes(input.readShort()) & 65535;
            if (Integer.reverseBytes(input.readInt()) != id) throw new IOException("PTP 事务号不匹配");
            int n = length - 12;
            if (kind == 3) {
                if (n > 20 || n % 4 != 0) throw new IOException("PTP 参数无效");
                for (int i = 0; i < n; i += 4) input.readInt();
                if (code != OK) throw new Refused(op, params, code);
                return reply;
            }
            int limit = target == null ? 4 * CHUNK : target.length;
            if (kind != 2 || index != 0 || code != op || n > limit)
                throw new IOException("PTP 数据包无效");
            reply.length = n;
            reply.data = target == null ? new byte[n] : target;
            input.readFully(reply.data, 0, n);
        }
        throw new IOException("相机未返回结果");
    }

    private static void release(Socket socket) {
        if (socket != null) try { socket.close(); } catch (IOException ignored) { }
    }

    private void releaseSockets() {
        release(command);
        release(events);
        release(view);
    }

    private void finishSession() {
        try {
            command.setSoTimeout(600);
            if(live!=null)live.stop();
            if(locked)try{request(0x9027);}catch(Refused ignored){}
            if(captureSession>=0)try{request(0x1018,captureSession);}catch(Refused ignored){}
            request(CLOSE);
            output.write(le(8).putInt(8).putInt(-1).array());
        } catch (IOException ignored) {
            // Some cameras turn off their access point while answering CloseSession.
        } finally { releaseSockets(); }
    }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        // Cancel a blocked read immediately, even when close is called from the UI thread.
        if (!serial.tryLock()) {
            releaseSockets();
            return;
        }
        try {
            if (!session || command.isClosed()) { releaseSockets(); return; }
            new Thread(new Runnable() {
                @Override public void run() { finishSession(); }
            }, "xtlink-disconnect").start();
        } finally { serial.unlock(); }
    }
}

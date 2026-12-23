package cn.xtlink.camera;

import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.*;
import javax.net.SocketFactory;

/** A local-only scripted peer. No device, Internet access or Android APIs required. */
public final class FujiWifiTest {
    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();
    private static final int MIB = 1048576;
    private static final byte[] FILE = new byte[2 * MIB + 703];
    private static final byte[] PREVIEW = { (byte)255, (byte)216, 3, 4, (byte)255, (byte)217 };
    private static final String NAME = "DSCF2739.JPG";
    private static final String WHEN = "20240809T140114";
    static {
        for (int i = 0; i < FILE.length; i++) FILE[i] = (byte)(i * 13 + (i >> 10));
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static ByteBuffer little(int n) {
        return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static ByteBuffer packet(InputStream in) throws IOException {
        DataInputStream data = new DataInputStream(in);
        int n = Integer.reverseBytes(data.readInt());
        check(n >= 8 && n <= 128, "unexpected outgoing length " + n);
        ByteBuffer b = little(n);
        data.readFully(b.array(), 4, n - 4);
        b.position(4);
        return b;
    }

    private static void write(OutputStream out, byte[] frame) throws IOException {
        out.write(frame, 0, 3);
        out.write(frame, 3, 6);
        for (int off = 9; off < frame.length; off += 15739)
            out.write(frame, off, Math.min(15739, frame.length - off));
    }

    private static byte[] info(int size) {
        ByteBuffer b = little(120);
        b.putInt(0x10000001).putShort((short)0x3801).putShort((short)0).putInt(size);
        b.position(52);
        for (String s : new String[]{NAME, WHEN}) {
            b.put((byte)(s.length() + 1)).put(s.getBytes(StandardCharsets.UTF_16LE)).putShort((short)0);
        }
        return b.array();
    }

    // Route auxiliary requests to private ephemeral loopback ports to avoid collisions.
    private static final class Channels extends SocketFactory implements Closeable {
        final ServerSocket event, preview;
        Channels() throws IOException {
            event = new ServerSocket(0, 1, LOOPBACK);
            preview = new ServerSocket(0, 1, LOOPBACK);
            event.setSoTimeout(2500);
            preview.setSoTimeout(2500);
        }
        @Override public Socket createSocket() {
            return new Socket() {
                @Override public void connect(SocketAddress dest, int timeout) throws IOException {
                    InetSocketAddress a = (InetSocketAddress) dest;
                    check(a.getAddress().equals(LOOPBACK), "unexpected destination");
                    check(a.getPort() == 55741 || a.getPort() == 55742, "unexpected port");
                    super.connect((a.getPort() == 55741 ? event : preview).getLocalSocketAddress(), timeout);
                }
            };
        }
        public Socket createSocket(String h, int p) {throw new AssertionError();}
        public Socket createSocket(String h, int p, InetAddress l, int lp) {throw new AssertionError();}
        public Socket createSocket(InetAddress h, int p) {throw new AssertionError();}
        public Socket createSocket(InetAddress h, int p, InetAddress l, int lp) {throw new AssertionError();}
        public void close() throws IOException { event.close(); preview.close(); }
    }

    private enum Scenario {
        GALLERY, LEGACY, BAD_ID, SHORT_DATA, CANCEL,
        BLE_GALLERY, BLE_GET_HANDLES, BLE_LOW_VERSION, BLE_UNSUPPORTED, BLE_DENIED,
        BLE_BAD_LIST, BLE_EMPTY, BLE_SHORT_DATA;

        boolean ble() { return name().startsWith("BLE_"); }
        boolean extended() { return ble() && this != BLE_UNSUPPORTED; }
        boolean shortData() { return this == SHORT_DATA || this == BLE_SHORT_DATA; }
        boolean noDownload() { return this == BLE_DENIED || this == BLE_BAD_LIST || this == BLE_EMPTY; }
    }

    private static final int NEWEST = 0x80000035, OLDER = 0x10000021;
    private static byte[] list() {
        return little(12).putInt(2).putInt(OLDER).putInt(NEWEST).array();
    }

    private static void serve(Socket socket, Channels channels, Scenario scenario,
                              CountDownLatch waiting) throws Exception {
        socket.setSoTimeout(4500);
        socket.setTcpNoDelay(true);
        InputStream in = socket.getInputStream();
        OutputStream out = socket.getOutputStream();
        for (int attempt = 0; ; ++attempt) {
            ByteBuffer hello = packet(in);
            check(hello.capacity() == 82 && hello.getInt() == 1, "init header");
            check(hello.getInt() == 0x8f53e4f2 && hello.getInt() == 0x5d48a5ad, "init marker");
            check(new String(hello.array(), 28, 14, StandardCharsets.UTF_16LE).equals("XT Link"), "client name");
            if (scenario == Scenario.GALLERY && attempt == 0) {
                write(out, little(12).putInt(12).putInt(5).putInt(0x2019).array());
            } else {
                write(out, little(68).putInt(68).putInt(2).array());
                break;
            }
        }
        int polls = 0, viewId = 0, offset = 0, primed = 0;
        int mode = scenario == Scenario.LEGACY || scenario == Scenario.BLE_LOW_VERSION
                ? 2 : (scenario == Scenario.BLE_EMPTY ? 20 : 6);
        int newest = scenario.extended() ? NEWEST : 1;
        boolean xapp = false, original = false, attemptedXapp = false;
        int albumStep = 0;
        boolean accurate = false, requested = false, done = false;
        boolean busy = scenario == Scenario.GALLERY;
        Socket aux = null, video = null;
        try {
            for (int t = 1; !done; ++t) {
                ByteBuffer b = packet(in);
                check(b.getShort() == 1, "not a PTP command");
                int op = b.getShort() & 65535;
                check(b.getInt() == t, "nonsequential transaction");
                int arg = b.hasRemaining() ? b.getInt() : 0;
                byte[] data = null;
                int rc = 0x2001;
                switch (op) {
                    case 0x1002:
                        check(t == 1 && arg == 1, "first session transaction");
                        if (scenario == Scenario.BAD_ID) {
                            write(out, little(12).putInt(12).putInt(0x20010003).putInt(t + 1).array());
                            check(in.read() == -1, "client accepted another transaction");
                            return;
                        }
                        if (scenario == Scenario.CANCEL) {
                            waiting.countDown();
                            check(in.read() == -1, "pending session not cancelled");
                            return;
                        }
                        break;
                    case 0x1015:
                        if (arg == 0xd212) {
                            int state = polls++ == 0 ? 0 : mode;
                            data = little(14).putShort((short)2).putShort((short)0xdf00)
                                    .putInt(state).putShort((short)0xd222).putInt(68).array();
                        } else if (arg == 0xdf25) data = little(4).putInt(4).array();
                        else if (arg == 0xdf24) data = little(4).putInt(scenario == Scenario.BLE_LOW_VERSION ? 0x20006 : 0x2000a).array();
                        else if (arg == 0xdf22) data = little(4).putInt(5).array();
                        else if (arg == 0xd244) {
                            check(mode != 2, "card slot query unsafe in view-all mode");
                            if (xapp) check(albumStep++ == 4, "card query before gallery init");
                            data = new byte[]{1};
                        } else if (arg == 0xdf28) {
                            check(xapp && albumStep++ == 0, "version negotiation outside album");
                            data = little(4).putInt(1).array();
                        } else if (arg == 0xd22b) {
                            check(albumStep++ == 8, "expected import filters first");
                            data = little(4).putInt(0).array();
                        } else if (arg == 0xd620) {
                            check(albumStep++ == 10, "expected dates before object count");
                            data = little(4).putInt(2).array();
                        } else if (arg == 0xd621) {
                            check(albumStep++ == 11, "expected object count before list");
                            if (scenario == Scenario.BLE_GET_HANDLES) rc = 0x200a;
                            else if (scenario == Scenario.BLE_BAD_LIST) data = Arrays.copyOf(list(), 8);
                            else data = list();
                        }
                        else throw new AssertionError("unexpected property " + arg);
                        break;
                    case 0x9054:
                        if (mode == 2) check(albumStep++ == 4, "wrong view-all setup");
                        check(albumStep++ == 5 && arg == 0x10000001, "bad preview handle");
                        if (scenario == Scenario.BLE_EMPTY) rc = 0x2013;
                        else data = info(167936);
                        break;
                    case 0x9055:
                        check(albumStep++ == 6 && arg == 0x10000001, "missing current preview");
                        data = PREVIEW;
                        break;
                    case 0x9050:
                        check(albumStep++ == 7 && b.capacity() == 12, "bad filters request");
                        break;
                    case 0x9053:
                        check(albumStep++ == 9 && arg == 0 && b.getInt() == 30000, "bad import dates request");
                        break;
                    case 0x1007:
                        check(scenario == Scenario.BLE_GET_HANDLES && albumStep == 12, "unexpected handles fallback");
                        check(arg == -1 && b.getInt() == 0 && b.getInt() == 0, "bad object handle request");
                        data = list();
                        break;
                    case 0x1016:
                        ByteBuffer v = packet(in);
                        check(v.getInt() == 0x10160002 && v.getInt() == t, "unpaired property data");
                        int width = v.remaining();
                        int value = width == 2 ? v.getShort() : v.getInt();
                        if (arg == 0xdf01) {
                            if (value == 20) {
                                check(width == 2 && scenario.ble(), "wrong profile");
                                attemptedXapp = true;
                                if (scenario == Scenario.BLE_DENIED) rc = 0x200f;
                                else if (scenario == Scenario.BLE_UNSUPPORTED) rc = 0x201c;
                                else xapp = true; // DF00 can stay at 6 after accepting DF01 = 20
                                break;
                            }
                            check(!scenario.extended(), "unexpected switch to legacy mode");
                            if (scenario == Scenario.BLE_UNSUPPORTED) check(attemptedXapp, "did not try XApp");
                            check(width == 2 && (value == 2 || value == 5 || value == 11), "client mode");
                            if (busy) { busy = false; rc = 0x2019; }
                            else if (value == 11) { check(viewId == -1, "remote not stopped"); mode = 11; }
                        } else if (arg == 0xdf00) check(value == 6 && width == 2, "camera state");
                        else if (arg == 0xdf24) check(value == 0x2000c && width == 4, "remote version");
                        else if (arg == 0xdf25 || arg == 0xdf22) check(value == 5 && width == 4, "gallery version");
                        else if (arg == 0xdf28) {
                            check(xapp && albumStep++ == 1 && width == 4 && value == 1, "version not echoed");
                        } else if (arg == 0xd226) {
                            check(xapp && width == 2, "resize flag outside XApp");
                            if (albumStep == 2) {check(value == 0, "wrong default"); albumStep++;}
                            else {
                                check(albumStep == 12 && value == (original ? 0 : 2), "original not requested/restored");
                                original = value == 2;
                            }
                        } else if (arg == 0xd227) {
                            if (xapp && albumStep == 3) {
                                check(width == 2 && value == 0, "wrong size init");
                                albumStep++;
                                break;
                            }
                            check(width == 2 && value == (accurate ? 0 : 1), "size mode not restored");
                            accurate = value == 1;
                            primed = 0;
                        } else throw new AssertionError("unexpected write " + arg);
                        break;
                    case 0x902b: check(!xapp, "XApp should not start live view"); data = new byte[]{0, 0}; break;
                    case 0x101c:
                        check(arg == 0 && b.getInt() == 0, "remote session request");
                        viewId = t;
                        break;
                    case 0x1018:
                        check(arg == viewId && viewId > 0, "wrong remote transaction");
                        aux = channels.event.accept();
                        video = channels.preview.accept();
                        viewId = -1;
                        break;
                    case 0x1008:
                        check(mode == 11 || mode == 2 || (xapp && albumStep == 12), "not in gallery");
                        if (xapp) check(arg == NEWEST || arg == OLDER, "invented handle");
                        primed = arg;
                        data = info(accurate ? FILE.length : 167936);
                        break;
                    case 0x100a:
                        check(primed == arg, "thumbnail needs metadata first");
                        if (arg == newest) data = PREVIEW; else rc = 0x2010;
                        break;
                    case 0x101b:
                        check(accurate && primed == arg && arg == newest, "unprimed download");
                        if (xapp) check(original, "resized transfer requested");
                        requested = true;
                        int start = b.getInt(), n = b.getInt();
                        check(start == offset && n == Math.min(FILE.length - offset, MIB), "bad offset or size");
                        if (scenario.shortData() && offset > 0) data = new byte[0];
                        else {
                            data = Arrays.copyOfRange(FILE, start, start + n);
                            offset += n;
                        }
                        break;
                    case 0x1003:
                        check(!accurate && !original && (requested != scenario.noDownload()), "transfer not cleaned up");
                        done = true;
                        break;
                    default: throw new AssertionError("unexpected command " + Integer.toHexString(op));
                }
                if (data != null) write(out, little(12 + data.length).putInt(12 + data.length)
                        .putShort((short)2).putShort((short)op).putInt(t).put(data).array());
                write(out, little(12).putInt(12).putShort((short)3).putShort((short)rc).putInt(t).array());
            }
            check(packet(in).getInt() == -1, "missing goodbye");
        } finally {
            if (aux != null) aux.close();
            if (video != null) video.close();
        }
    }

    private static void test(Scenario scenario) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch waiting = new CountDownLatch(1);
        try (ServerSocket listen = new ServerSocket(0, 1, LOOPBACK); Channels aux = new Channels()) {
            listen.setSoTimeout(5000);
            Future<Void> server = pool.submit(() -> {
                try (Socket s = listen.accept()) { serve(s, aux, scenario, waiting); }
                return null;
            });
            Socket device = new Socket(LOOPBACK, listen.getLocalPort());
            try (FujiWifi camera = scenario.ble() ? new FujiWifi(device, aux, true) : new FujiWifi(device, aux)) {
                if (scenario == Scenario.CANCEL) {
                    Future<Boolean> started = pool.submit(() -> {
                        try { camera.open(s -> {}); return true; }
                        catch (SocketException disconnected) { return false; }
                    });
                    check(waiting.await(2, TimeUnit.SECONDS), "not waiting for camera");
                    camera.close();
                    check(!started.get(2, TimeUnit.SECONDS), "cancel did not stop open");
                } else if (scenario == Scenario.BAD_ID) {
                    try { camera.open(s -> {}); throw new AssertionError("accepted mismatched response"); }
                    catch (SocketException expected) { check(expected.getCause() != null, "wrong cause"); }
                } else if (scenario == Scenario.BLE_BAD_LIST || scenario == Scenario.BLE_DENIED) {
                    try { camera.open(s -> {}); throw new AssertionError("invalid album accepted"); }
                    catch (IOException expected) {
                        check(expected.getMessage().contains(scenario == Scenario.BLE_DENIED ? "200F" : "目录不完整"),
                                "wrong failure " + expected);
                    }
                } else if (scenario == Scenario.BLE_EMPTY) {
                    camera.open(s -> {});
                    check(camera.list().isEmpty(), "invented photos when no card");
                } else {
                    camera.open(s -> {});
                    List<Photo> photos = camera.list();
                    if (scenario.extended())
                        check(photos.size() == 2 && photos.get(0).id == NEWEST && photos.get(1).id == OLDER,
                                "lost non-contiguous handles");
                    else check(photos.size() == 68 && photos.get(67).id == 68, "wrong gallery size");
                    camera.keepAlive();
                    Photo first = photos.get(0);
                    camera.inspect(first);
                    check(first.time > 0 && first.format == 0x3801 && first.name.equals(NAME), "bad metadata");
                    check(first.size == 0, "placeholder exposed");
                    check(camera.thumbnail(photos.get(1)) == null, "missing thumbnail");
                    check(Arrays.equals(PREVIEW, camera.thumbnail(first)), "wrong thumbnail");
                    ByteArrayOutputStream sink = new ByteArrayOutputStream();
                    if (scenario.shortData()) {
                        try { camera.download(first, sink); throw new AssertionError("accepted short read"); }
                        catch (IOException expected) { check(sink.size() == MIB, "unexpected partial length"); }
                    } else {
                        camera.download(first, sink);
                        check(Arrays.equals(FILE, sink.toByteArray()) && first.size == FILE.length, "corrupt file");
                    }
                    camera.keepAlive();
                }
            } catch (Throwable failure) {
                if (server.isDone()) server.get();
                throw failure;
            }
            server.get(5, TimeUnit.SECONDS);
            System.out.println("PASS " + scenario);
        } finally { pool.shutdownNow(); }
    }

    public static void main(String[] args) throws Exception {
        for (Scenario scenario : Scenario.values()) test(scenario);
    }
}

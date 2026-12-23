package cn.xtlink.camera;

import android.content.Context;
import static cn.xtlink.camera.Diagnostics.Event.*;
import android.net.ConnectivityManager;
import android.net.MacAddress;
import android.net.Network;
import android.net.LinkProperties;
import android.net.LinkAddress;
import java.net.Inet4Address;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Main-thread owner of one temporary, system-approved camera Wi-Fi request. */
public final class CameraNetwork implements AutoCloseable {
    public interface Listener {
        void ready(Network network);
        void failed(String reason);
    }

    private static final int WAIT_MS = 45_000;
    private final ConnectivityManager manager;
    private final Listener listener;
    private final Diagnostics diag;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Attempt current;

    public CameraNetwork(Context context, Listener listener) {
        manager = context.getSystemService(ConnectivityManager.class);
        this.listener = listener;
        diag = XTLink.log(context);
    }

    /** Caller supplies the paired camera's SSID and optional Wi-Fi BSSID, never a BLE address. */
    public void request(String ssid, String bssid) {
        if (manager == null) {
            diag.mark(WIFI_FAIL);
            listener.failed("手机没有可用的网络服务");
            return;
        }
        final MacAddress ap;
        final NetworkRequest request;
        try {
            if (ssid == null || ssid.trim().isEmpty() || ssid.indexOf('\0') >= 0
                    || ssid.getBytes(StandardCharsets.UTF_8).length > 32) {
                throw new IllegalArgumentException();
            }
            ap = address(bssid);
            if (current != null && ssid.equals(current.ssid) && Objects.equals(ap, current.ap)) return;
            WifiNetworkSpecifier.Builder target = new WifiNetworkSpecifier.Builder().setSsid(ssid);
            if (ap != null) target.setBssid(ap);
            request = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .setNetworkSpecifier(target.build())
                    .build();
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            close();
            diag.mark(WIFI_INVALID);
            listener.failed("相机返回的 Wi-Fi 信息无效，请重新连接蓝牙");
            return;
        }

        close();
        Attempt attempt = new Attempt(ssid, ap);
        current = attempt;
        try {
            // Do not bind the whole process. Only camera sockets should use the returned Network.
            manager.requestNetwork(request, attempt, main, WAIT_MS);
        } catch (SecurityException denied) {
            current = null;
            diag.problem(DENIED,denied);
            listener.failed(Build.VERSION.SDK_INT >= 33
                    ? "请允许附近设备权限，再连接相机 Wi-Fi"
                    : "请开启定位并允许精确位置权限，再连接相机 Wi-Fi");
        } catch (RuntimeException rejected) {
            // Android also throws a runtime exception if the per-app request limit is reached.
            current = null;
            diag.problem(WIFI_FAIL,rejected);
            listener.failed("系统未能发起连接，请检查 Wi-Fi 或在系统设置中手动连接");
        }
    }

    private static MacAddress address(String value) {
        if (value == null || value.isEmpty()) return null;
        if (value.matches("[0-9a-fA-F]{12}")) {
            value = value.replaceAll("(..)(?!$)", "$1:");
        }
        MacAddress mac = MacAddress.fromString(value);
        if (mac.getAddressType() != MacAddress.TYPE_UNICAST
                || "00:00:00:00:00:00".equals(mac.toString())
                || "02:00:00:00:00:00".equals(mac.toString())) {
            throw new IllegalArgumentException();
        }
        return mac;
    }

    @Override public void close() {
        Attempt old = current;
        current = null;
        if (old == null) return;
        main.removeCallbacks(old.waitForAddress);
        try {
            manager.unregisterNetworkCallback(old);
        } catch (IllegalArgumentException | SecurityException alreadyReleased) {
            // A timed-out request may have been released by the system before cancellation.
        }
    }

    private final class Attempt extends ConnectivityManager.NetworkCallback {
        final String ssid;
        final MacAddress ap;
        final long start = SystemClock.elapsedRealtime();
        Network connected;
        boolean delivered;
        final Runnable waitForAddress=()->{
            if(current!=this || delivered)return;
            diag.mark(IP_TIMEOUT);
            fail("已连接相机 Wi-Fi，但手机未获取相机网段的地址。请保留此无互联网连接并重试。");
        };

        Attempt(String ssid, MacAddress ap) {
            this.ssid = ssid;
            this.ap = ap;
        }

        @Override public void onAvailable(Network network) {
            if (current != this) return;
            if (connected == null) {
                connected = network;
                // onAvailable can precede DHCP on phones that keep cellular as their default route.
                diag.mark(IP_WAIT);
                main.postDelayed(waitForAddress,8000);
            } else if (!connected.equals(network)) {
                diag.mark(WIFI_SWITCHED);fail("相机 Wi-Fi 已切换，请重新连接");
            }
        }

        @Override public void onLinkPropertiesChanged(Network network,LinkProperties links) {
            if(current!=this || delivered || !network.equals(connected))return;
            for(LinkAddress link:links.getLinkAddresses()){
                if(!(link.getAddress() instanceof Inet4Address))continue;
                byte[] addr=link.getAddress().getAddress();
                if((addr[0]&255)!=192 || (addr[1]&255)!=168 || addr[2]!=0
                        || (addr[3]&255)<2 || (addr[3]&255)>254)continue;
                delivered=true;
                main.removeCallbacks(waitForAddress);
                listener.ready(network);
                return;
            }
        }

        @Override public void onLost(Network network) {
            if (current == this && network.equals(connected)) {diag.mark(WIFI_LOST);fail("相机 Wi-Fi 已断开，请重新连接");}
        }

        @Override public void onUnavailable() {
            if (current != this || connected != null) return;
            boolean timeout=SystemClock.elapsedRealtime() - start >= WAIT_MS;
            diag.mark(timeout?WIFI_TIMEOUT:WIFI_UNAVAILABLE);
            fail(timeout
                    ? "等待相机 Wi-Fi 超时，请重新开启相机无线通信"
                    : "未能加入相机 Wi-Fi，请确认已开启 Wi-Fi 并允许系统连接");
        }

        private void fail(String message) {
            close();
            listener.failed(message);
        }
    }
}

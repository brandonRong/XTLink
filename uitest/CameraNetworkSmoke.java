import android.net.ConnectivityManager;
import android.net.ConnectivityManager.NetworkCallback;
import android.net.MacAddress;
import android.net.Network;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Handler;
import android.os.Looper;

import cn.xtlink.camera.CameraNetwork;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowNetwork;
import org.robolectric.shadows.ShadowSystemClock;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, shadows=CameraNetworkSmoke.SystemWifi.class)
public class CameraNetworkSmoke {
    private static final String SSID = "FUJIFILM-X-T3-TEST";
    private static final String AP = "06:11:22:33:44:55";
    private static final class Registration {
        NetworkRequest request;
        NetworkCallback callback;
        Handler handler;
        int timeout;
        boolean released;
        void available(Network network) { handler.post(() -> callback.onAvailable(network)); }
        void address(Network n,String ip) {
            LinkProperties links=new LinkProperties();
            links.addLinkAddress(new LinkAddress(ip));
            handler.post(()->callback.onLinkPropertiesChanged(n,links));
        }
        void lost(Network network) { handler.post(() -> callback.onLost(network)); }
        void unavailable() { handler.post(callback::onUnavailable); }
    }

    @Implements(ConnectivityManager.class)
    public static class SystemWifi {
        static final List<Registration> history = new ArrayList<>();
        static boolean deny;
        @Implementation protected void requestNetwork(NetworkRequest request, NetworkCallback callback,
                                                        Handler handler, int timeout) {
            if (deny) throw new SecurityException();
            assertSame(Looper.getMainLooper(), handler.getLooper());
            for (Registration prior : history) assertTrue("Leaked request", prior.released);
            Registration r = new Registration();
            r.request = request;
            r.callback = callback;
            r.handler = handler;
            r.timeout = timeout;
            history.add(r);
        }
        @Implementation protected void unregisterNetworkCallback(NetworkCallback cb) {
            for (Registration r : history) {
                if (r.callback == cb) {
                    assertFalse("Callback unregistered twice", r.released);
                    r.released = true;
                    return;
                }
            }
            fail("Released an unknown callback");
        }
        @Implementation protected boolean bindProcessToNetwork(Network network) {
            throw new AssertionError("Global network changed");
        }
    }

    private CameraNetwork connection;
    private final List<Network> connections = new ArrayList<>();
    private final List<String> errors = new ArrayList<>();
    private static void dispatch() { Shadows.shadowOf(Looper.getMainLooper()).idle(); }

    @Before public void start() {
        SystemWifi.history.clear();
        SystemWifi.deny = false;
        connection = new CameraNetwork(RuntimeEnvironment.getApplication(), new CameraNetwork.Listener() {
            @Override public void ready(Network n) {
                assertSame(Looper.getMainLooper(), Looper.myLooper());
                connections.add(n);
            }
            @Override public void failed(String reason) {
                assertSame(Looper.getMainLooper(), Looper.myLooper());
                errors.add(reason);
            }
        });
    }

    @After public void finish() {
        connection.close();
        for (Registration r : SystemWifi.history) assertTrue(r.released);
    }

    @Test public void connectsToExactLocalWifiAndRetainsUntilLost() {
        connection.request(SSID, "061122334455");
        connection.request(SSID, AP);
        assertEquals(1, SystemWifi.history.size());
        Registration r = SystemWifi.history.get(0);
        assertTrue(r.request.hasTransport(NetworkCapabilities.TRANSPORT_WIFI));
        assertFalse(r.request.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR));
        assertFalse(r.request.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
        assertEquals(new WifiNetworkSpecifier.Builder().setSsid(SSID)
                .setBssid(MacAddress.fromString(AP)).build(), r.request.getNetworkSpecifier());
        Network wifi = ShadowNetwork.newInstance(401);
        r.available(wifi);
        r.available(wifi);
        r.address(wifi,"192.168.0.21/24");
        r.address(wifi,"192.168.0.21/24");
        r.lost(ShadowNetwork.newInstance(402));
        dispatch();
        assertEquals(1, connections.size());
        assertSame(wifi, connections.get(0));
        assertTrue(errors.isEmpty());
        assertFalse(r.released);
        r.lost(wifi);
        r.lost(wifi);
        dispatch();
        assertEquals(1, errors.size());
        assertTrue(r.released);
    }

    @Test public void waitsForCameraIpv4OnTheRequestedWifiOnly() {
        connection.request(SSID,AP);
        Registration r=SystemWifi.history.get(0);
        Network wifi=ShadowNetwork.newInstance(420);
        r.available(wifi);
        r.address(wifi,"fe80::2/64");
        r.address(ShadowNetwork.newInstance(421),"192.168.0.2/24");
        r.address(wifi,"10.30.0.1/24");
        dispatch();
        assertTrue(connections.isEmpty());
        r.address(wifi,"192.168.0.100/24");
        dispatch();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(9));
        assertEquals(1,connections.size());
        assertSame(wifi,connections.get(0));
        assertTrue(errors.isEmpty());
    }

    @Test public void noCameraAddressReleasesRequestAndIgnoresLateDhcp() {
        connection.request(SSID,AP);
        Registration r=SystemWifi.history.get(0);
        Network wifi=ShadowNetwork.newInstance(422);
        r.available(wifi);
        dispatch();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(9));
        assertTrue(r.released);
        r.address(wifi,"192.168.0.2/24");
        dispatch();
        assertTrue(connections.isEmpty());
        assertEquals(1,errors.size());
        assertTrue(errors.get(0).contains("地址"));
    }

    @Test public void replacementAndCancelIgnoreDelayedCallbacks() {
        connection.request(SSID, null);
        Registration old = SystemWifi.history.get(0);
        assertEquals(new WifiNetworkSpecifier.Builder().setSsid(SSID).build(),
                old.request.getNetworkSpecifier());
        old.available(ShadowNetwork.newInstance(403));
        connection.request(SSID + "B", AP);
        assertTrue(old.released);
        old.unavailable();
        dispatch();
        assertTrue(connections.isEmpty());
        assertTrue(errors.isEmpty());
        Registration active = SystemWifi.history.get(1);
        active.available(ShadowNetwork.newInstance(404));
        connection.close();
        connection.close();
        dispatch();
        assertTrue(active.released);
        assertTrue(connections.isEmpty());
        assertTrue(errors.isEmpty());
    }

    @Test public void failedApprovalAndTimeoutReleaseAndAllowRetry() {
        connection.request(SSID, null);
        Registration denied = SystemWifi.history.get(0);
        denied.unavailable();
        denied.unavailable();
        dispatch();
        assertTrue(denied.released);
        assertEquals(1, errors.size());
        connection.request(SSID, null);
        Registration waiting = SystemWifi.history.get(1);
        assertTrue(waiting.timeout > 0 && waiting.timeout <= 60_000);
        ShadowSystemClock.advanceBy(Duration.ofMillis(waiting.timeout + 1));
        waiting.unavailable();
        dispatch();
        assertTrue(waiting.released);
        assertEquals(2, errors.size());
        assertTrue(errors.get(1).contains("超时"));
        assertTrue(connections.isEmpty());
    }

    @Test public void invalidIdentityAndMissingPermissionNeverJoinAnotherWifi() {
        connection.request("", null);
        connection.request(SSID, "ff:ff:ff:ff:ff:ff");
        connection.request(SSID, "not-a-mac");
        connection.request("富士富士富士富士富士富士", null);
        assertEquals(4, errors.size());
        SystemWifi.deny = true;
        connection.request(SSID, AP);
        assertTrue(errors.get(4).contains("权限"));
        assertTrue(SystemWifi.history.isEmpty());
        assertTrue(connections.isEmpty());
    }
}

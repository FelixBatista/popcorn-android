package butter.droid.base.utils;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.net.Inet4Address;
import java.net.InetAddress;

import butter.droid.base.ButterApplication;

public final class NetworkUtils {
    private NetworkUtils() {}

    private static NetworkCapabilities activeCapabilities(Context context) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        if (manager == null) return null;
        Network network = manager.getActiveNetwork();
        return network == null ? null : manager.getNetworkCapabilities(network);
    }

    public static boolean isWifiConnected(Context context) {
        NetworkCapabilities capabilities = activeCapabilities(context);
        return capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }

    public static boolean isEthernetConnected(Context context) {
        NetworkCapabilities capabilities = activeCapabilities(context);
        return capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
    }

    public static boolean isNetworkConnected(Context context) {
        return activeCapabilities(context) != null;
    }

    /** Use the active network for both Wi-Fi and Ethernet TV boxes. */
    public static String getLocalIPAddress() {
        ConnectivityManager manager = ButterApplication.getAppContext()
                .getSystemService(ConnectivityManager.class);
        if (manager != null) {
            Network network = manager.getActiveNetwork();
            LinkProperties properties = network == null ? null : manager.getLinkProperties(network);
            if (properties != null) {
                for (LinkAddress link : properties.getLinkAddresses()) {
                    InetAddress address = link.getAddress();
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                        return address.getHostAddress();
                    }
                }
            }
        }
        return "127.0.0.1";
    }
}

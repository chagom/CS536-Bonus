package com.goeum.glass_sender;

import android.content.Context;
import android.net.wifi.p2p.WifiP2pConfig;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.Looper;
import android.util.Log;

/**
 * Wi-Fi Direct group owned by the glasses, for networks that block device-to-device traffic.
 * The phone joins it like a normal Wi-Fi network; the glasses are then at 192.168.49.1.
 */
final class WifiDirectGroup {
    private static final String TAG = "WifiDirect";
    private static WifiP2pManager manager;
    private static WifiP2pManager.Channel channel;

    /** name must start with "DIRECT-xy"; pass is 8..63 characters. */
    static void start(Context context, String name, String pass, int band) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        init(context);
        manager.removeGroup(channel, done(() -> {
            WifiP2pConfig config = new WifiP2pConfig.Builder()
                    .setNetworkName(name).setPassphrase(pass).setGroupOperatingBand(band).build();
            try {
                manager.createGroup(channel, config, new WifiP2pManager.ActionListener() {
                    @Override public void onSuccess() { Log.i(TAG, "group up: " + name); }
                    @Override public void onFailure(int reason) { Log.e(TAG, "group failed: " + reason); }
                });
            } catch (SecurityException error) {
                Log.e(TAG, "needs location permission", error);
            }
        }));
    }

    static void stop(Context context) {
        init(context);
        manager.removeGroup(channel, done(() -> Log.i(TAG, "group removed")));
    }

    private static void init(Context context) {
        if (manager != null) return;
        manager = (WifiP2pManager) context.getApplicationContext().getSystemService(Context.WIFI_P2P_SERVICE);
        channel = manager.initialize(context.getApplicationContext(), Looper.getMainLooper(), null);
    }

    private static WifiP2pManager.ActionListener done(Runnable next) {
        return new WifiP2pManager.ActionListener() {
            @Override public void onSuccess() { next.run(); }
            @Override public void onFailure(int reason) { next.run(); }   // e.g. no group to remove
        };
    }
}

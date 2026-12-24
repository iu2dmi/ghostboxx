package it.culdesac.ghostbox;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** Misura quanto cambia il segnale di reti Wi-Fi e dispositivi Bluetooth vicini. */
class RfScanner {

    interface Sink {
        void rf(int wifiCount, float wifiDelta, int bleCount, float bleDelta);
    }

    private final Context ctx;
    private final Sink sink;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean running = false;
    private WifiManager wifi;
    private BluetoothLeScanner ble;
    private ScanCallback cb;

    private final Map<String, Integer> wifiPrev = new HashMap<>();
    private long wifiStamp = 0;
    private float lastWd = -1;
    private long lastWifiScan = 0;

    private final Map<String, Integer> bleLast = new HashMap<>();
    private final Map<String, Long> bleSeen = new HashMap<>();
    private float bleSum = 0;
    private int bleN = 0;

    RfScanner(Context c, Sink s) {
        ctx = c.getApplicationContext();
        sink = s;
    }

    boolean start() {
        if (running) return true;
        wifi = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
        try {
            BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter ad = bm != null ? bm.getAdapter() : null;
            if (ad != null && ad.isEnabled()) {
                ble = ad.getBluetoothLeScanner();
                if (ble != null) {
                    cb = new ScanCallback() {
                        @Override
                        public void onScanResult(int callbackType, android.bluetooth.le.ScanResult r) {
                            onBle(r);
                        }
                    };
                    ble.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb);
                }
            }
        } catch (Exception e) {
            ble = null;
            cb = null;
        }
        running = true;
        h.postDelayed(tick, 3000);
        return wifi != null || ble != null;
    }

    void stop() {
        running = false;
        h.removeCallbacks(tick);
        if (ble != null && cb != null) {
            try {
                ble.stopScan(cb);
            } catch (Exception ignored) {
            }
        }
        ble = null;
        cb = null;
        synchronized (this) {
            bleLast.clear();
            bleSeen.clear();
            bleSum = 0;
            bleN = 0;
        }
        wifiPrev.clear();
        wifiStamp = 0;
        lastWd = -1;
    }

    private synchronized void onBle(android.bluetooth.le.ScanResult r) {
        String a = r.getDevice().getAddress();
        int rssi = r.getRssi();
        Integer p = bleLast.put(a, rssi);
        if (p != null) {
            bleSum += Math.abs(rssi - p);
            bleN++;
        }
        bleSeen.put(a, System.currentTimeMillis());
    }

    private void readWifi() {
        try {
            if (wifi == null) return;
            long now = System.currentTimeMillis();
            if (now - lastWifiScan > 30000) {
                lastWifiScan = now;
                try {
                    wifi.startScan();
                } catch (Exception ignored) {
                }
            }
            List<android.net.wifi.ScanResult> res = wifi.getScanResults();
            if (res == null || res.isEmpty()) return;
            long stamp = 0;
            for (android.net.wifi.ScanResult s : res) {
                if (s.timestamp > stamp) stamp = s.timestamp;
            }
            wifiCountNow = res.size();
            if (stamp == wifiStamp) return;
            wifiStamp = stamp;
            float sum = 0;
            int n = 0;
            Map<String, Integer> cur = new HashMap<>();
            for (android.net.wifi.ScanResult s : res) {
                cur.put(s.BSSID, s.level);
                Integer p = wifiPrev.get(s.BSSID);
                if (p != null) {
                    sum += Math.abs(s.level - p);
                    n++;
                }
            }
            wifiPrev.clear();
            wifiPrev.putAll(cur);
            if (n > 0) lastWd = sum / n;
        } catch (Exception ignored) {
        }
    }

    private int wifiCountNow = 0;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            readWifi();
            long now = System.currentTimeMillis();
            int bc = 0;
            float bd;
            synchronized (RfScanner.this) {
                for (Long t : bleSeen.values()) {
                    if (now - t < 10000) bc++;
                }
                bd = bleN > 0 ? bleSum / bleN : -1;
                bleSum = 0;
                bleN = 0;
                Iterator<Map.Entry<String, Long>> it = bleSeen.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry<String, Long> e = it.next();
                    if (now - e.getValue() > 30000) {
                        bleLast.remove(e.getKey());
                        it.remove();
                    }
                }
            }
            sink.rf(wifiCountNow, lastWd, bc, bd);
            h.postDelayed(this, 5000);
        }
    };
}

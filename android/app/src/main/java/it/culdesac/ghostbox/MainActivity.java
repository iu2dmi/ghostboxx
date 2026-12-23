package it.culdesac.ghostbox;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.JavascriptInterface;
import android.widget.Toast;

import androidx.webkit.WebViewAssetLoader;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class MainActivity extends Activity {

    private static final String HOST = "appassets.androidplatform.net";
    private static final String HOME = "https://" + HOST + "/assets/www/index.html";
    private static final int REQ_PERM = 1;
    private static final int REQ_FILE = 2;

    private WebView web;
    private PermissionRequest pendingPerm;
    private ValueCallback<Uri[]> fileCb;
    private SensorManager sm;
    private final Map<String, SensorEventListener> listeners = new ConcurrentHashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        web = new WebView(this);
        web.setBackgroundColor(0xFF14110F);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        WebView.setWebContentsDebuggingEnabled(true);

        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .setDomain(HOST)
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return loader.shouldInterceptRequest(request.getUrl());
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        handlePermission(request);
                    }
                });
            }

            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                try {
                    startActivityForResult(params.createIntent(), REQ_FILE);
                } catch (Exception e) {
                    fileCb = null;
                    cb.onReceiveValue(null);
                    return false;
                }
                return true;
            }
        });

        web.addJavascriptInterface(new Bridge(), "GhostNative");
        web.loadUrl(HOME);
    }

    private boolean has(String perm) {
        return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    private void handlePermission(PermissionRequest request) {
        if (!HOST.equals(request.getOrigin().getHost())) {
            request.deny();
            return;
        }
        List<String> need = new ArrayList<>();
        for (String r : request.getResources()) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r) && !has(Manifest.permission.RECORD_AUDIO)) {
                need.add(Manifest.permission.RECORD_AUDIO);
            }
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r) && !has(Manifest.permission.CAMERA)) {
                need.add(Manifest.permission.CAMERA);
            }
        }
        if (need.isEmpty()) {
            request.grant(request.getResources());
        } else {
            if (pendingPerm != null) pendingPerm.deny();
            pendingPerm = request;
            requestPermissions(need.toArray(new String[0]), REQ_PERM);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code != REQ_PERM || pendingPerm == null) return;
        boolean ok = results.length > 0;
        for (int r : results) {
            if (r != PackageManager.PERMISSION_GRANTED) ok = false;
        }
        if (ok) pendingPerm.grant(pendingPerm.getResources());
        else pendingPerm.deny();
        pendingPerm = null;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE && fileCb != null) {
            fileCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data));
            fileCb = null;
        } else {
            super.onActivityResult(requestCode, resultCode, data);
        }
    }

    @Override
    protected void onDestroy() {
        for (SensorEventListener l : listeners.values()) sm.unregisterListener(l);
        listeners.clear();
        web.destroy();
        super.onDestroy();
    }

    private void toast(final String msg) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static int typeOf(String kind) {
        switch (kind) {
            case "mag": return Sensor.TYPE_MAGNETIC_FIELD;
            case "acc": return Sensor.TYPE_ACCELEROMETER;
            case "light": return Sensor.TYPE_LIGHT;
            case "press": return Sensor.TYPE_PRESSURE;
            default: return -1;
        }
    }

    private static long minIntervalMs(String kind) {
        switch (kind) {
            case "acc": return 33;
            case "mag": return 100;
            default: return 200;
        }
    }

    private void send(String kind, float[] v) {
        final String js = "window.onNativeSensor&&window.onNativeSensor('" + kind + "',"
                + v[0] + "," + (v.length > 1 ? v[1] : 0) + "," + (v.length > 2 ? v[2] : 0) + ")";
        web.post(new Runnable() {
            @Override
            public void run() {
                web.evaluateJavascript(js, null);
            }
        });
    }

    public class Bridge {

        @JavascriptInterface
        public boolean start(final String kind) {
            int type = typeOf(kind);
            if (type < 0) return false;
            Sensor sensor = sm.getDefaultSensor(type);
            if (sensor == null) return false;
            if (listeners.containsKey(kind)) return true;
            final long gap = minIntervalMs(kind);
            SensorEventListener l = new SensorEventListener() {
                private long last = 0;

                @Override
                public void onSensorChanged(SensorEvent e) {
                    long now = e.timestamp / 1000000L;
                    if (now - last < gap) return;
                    last = now;
                    send(kind, e.values);
                }

                @Override
                public void onAccuracyChanged(Sensor s, int accuracy) {
                }
            };
            listeners.put(kind, l);
            sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_GAME, new Handler(Looper.getMainLooper()));
            return true;
        }

        @JavascriptInterface
        public void stop(String kind) {
            SensorEventListener l = listeners.remove(kind);
            if (l != null) sm.unregisterListener(l);
        }

        private OutputStream saveOut = null;
        private String saveName = "";

        @JavascriptInterface
        public synchronized boolean saveBegin(String name, String mime) {
            try {
                if (saveOut != null) {
                    try { saveOut.close(); } catch (Exception ignored) { }
                    saveOut = null;
                }
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri == null) {
                    toast("Salvataggio non riuscito");
                    return false;
                }
                saveOut = getContentResolver().openOutputStream(uri);
                saveName = name;
                return saveOut != null;
            } catch (Exception e) {
                toast("Salvataggio non riuscito");
                return false;
            }
        }

        @JavascriptInterface
        public synchronized boolean saveChunk(String base64) {
            try {
                if (saveOut == null) return false;
                saveOut.write(Base64.decode(base64, Base64.DEFAULT));
                return true;
            } catch (Exception e) {
                try { saveOut.close(); } catch (Exception ignored) { }
                saveOut = null;
                toast("Salvataggio non riuscito");
                return false;
            }
        }

        @JavascriptInterface
        public synchronized boolean saveEnd() {
            try {
                if (saveOut == null) return false;
                saveOut.close();
                saveOut = null;
                toast("Salvato in Download: " + saveName);
                return true;
            } catch (Exception e) {
                saveOut = null;
                toast("Salvataggio non riuscito");
                return false;
            }
        }

        @JavascriptInterface
        public boolean saveFile(String name, String mime, String base64) {
            try {
                byte[] data = Base64.decode(base64, Base64.DEFAULT);
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri == null) {
                    toast("Salvataggio non riuscito");
                    return false;
                }
                OutputStream o = getContentResolver().openOutputStream(uri);
                try {
                    o.write(data);
                } finally {
                    o.close();
                }
                toast("Salvato in Download: " + name);
                return true;
            } catch (Exception e) {
                toast("Salvataggio non riuscito");
                return false;
            }
        }
    }
}

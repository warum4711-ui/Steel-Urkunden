package at.kellerberg.steelurkunden;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import android.provider.MediaStore;
import android.content.ContentValues;
import android.os.Build;
import android.os.Environment;
import java.io.FileOutputStream;
import java.io.OutputStream;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class MainActivity extends Activity {
    private static final int REQ_FILE = 4711;
    private static final int REQ_CAM = 4712;

    private WebView web;
    private SyncService sync;
    private ValueCallback<Uri[]> fileCallback;
    private boolean pageReady = false;
    private Uri pendingUri = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);

        web.addJavascriptInterface(new Bridge(), "AndroidApp");
        sync = new SyncService(this, new SyncService.Listener() {
            public void onIncoming(String id) { js("window.onSyncIncoming && window.onSyncIncoming()"); }
        });

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                pageReady = true;
                if (pendingUri != null) {
                    Uri u = pendingUri;
                    pendingUri = null;
                    sendFileToPage(u);
                }
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsAlert(WebView view, String url, String message, final android.webkit.JsResult result) {
                new android.app.AlertDialog.Builder(MainActivity.this).setTitle("Steel_RWE").setMessage(message)
                        .setPositiveButton("OK", (d, w) -> result.confirm())
                        .setOnCancelListener(d -> result.confirm()).show();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, final android.webkit.JsResult result) {
                new android.app.AlertDialog.Builder(MainActivity.this).setTitle("Steel_RWE").setMessage(message)
                        .setPositiveButton("OK", (d, w) -> result.confirm())
                        .setNegativeButton("Abbrechen", (d, w) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel()).show();
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String defaultValue, final android.webkit.JsPromptResult result) {
                final android.widget.EditText in = new android.widget.EditText(MainActivity.this);
                in.setText(defaultValue == null ? "" : defaultValue);
                in.setSingleLine(true);
                new android.app.AlertDialog.Builder(MainActivity.this).setTitle("Steel_RWE").setMessage(message).setView(in)
                        .setPositiveButton("OK", (d, w) -> result.confirm(in.getText().toString()))
                        .setNegativeButton("Abbrechen", (d, w) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel()).show();
                return true;
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                if (params != null && params.isCaptureEnabled()) {
                    try {
                        File f = PhotoProvider.photoFile(MainActivity.this);
                        if (f.exists()) f.delete();
                        Intent cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                        Uri out = Uri.parse("content://" + PhotoProvider.AUTHORITY + "/stage_photo.jpg");
                        cam.putExtra(MediaStore.EXTRA_OUTPUT, out);
                        cam.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivityForResult(cam, REQ_CAM);
                        return true;
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "Keine Kamera-App gefunden – bitte ein Foto aus der Galerie wählen", Toast.LENGTH_LONG).show();
                    }
                }
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try {
                    startActivityForResult(Intent.createChooser(i, "PractiScore-Datei (.psc) wählen"), REQ_FILE);
                } catch (Exception e) {
                    fileCallback = null;
                    Toast.makeText(MainActivity.this, "Kein Dateimanager gefunden", Toast.LENGTH_LONG).show();
                    return false;
                }
                return true;
            }
        });

        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    /** .psc wurde per "Teilen" oder "Öffnen mit" an die App geschickt */
    private void handleIntent(Intent intent) {
        if (intent == null) return;
        Uri uri = null;
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            Object o = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (o instanceof Uri) uri = (Uri) o;
        } else if (Intent.ACTION_VIEW.equals(action)) {
            uri = intent.getData();
        }
        if (uri == null) return;
        if (pageReady) sendFileToPage(uri);
        else pendingUri = uri;
    }

    private void sendFileToPage(Uri uri) {
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            String b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
            web.evaluateJavascript("window.loadFromNative && window.loadFromNative('" + b64 + "')", null);
        } catch (Exception e) {
            Toast.makeText(this, "Datei konnte nicht gelesen werden: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (fileCallback == null) return;
        if (requestCode == REQ_CAM) {
            File f = PhotoProvider.photoFile(this);
            fileCallback.onReceiveValue(resultCode == RESULT_OK && f.exists() && f.length() > 0 ? new Uri[]{ Uri.fromFile(f) } : null);
            fileCallback = null;
            return;
        }
        if (requestCode != REQ_FILE) return;
        Uri[] result = null;
        if (resultCode == RESULT_OK && data != null && data.getData() != null) {
            result = new Uri[]{ data.getData() };
        }
        fileCallback.onReceiveValue(result);
        fileCallback = null;
    }

    private void startPrint(String jobName) {
        PrintManager pm = (PrintManager) getSystemService(Context.PRINT_SERVICE);
        if (pm == null) {
            Toast.makeText(this, "Drucken wird auf diesem Gerät nicht unterstützt", Toast.LENGTH_LONG).show();
            return;
        }
        String name = (jobName == null || jobName.isEmpty()) ? "Steel_RWE" : jobName;
        PrintDocumentAdapter adapter = web.createPrintDocumentAdapter(name);
        PrintAttributes attrs = new PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
                .build();
        pm.print(name, adapter, attrs);
    }

    private byte[] httpGet(String address) throws Exception {
        String u = address;
        for (int hop = 0; hop < 8; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(20000);
            c.setReadTimeout(60000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) SteelUrkunden");
            c.setRequestProperty("Accept", "application/pdf,*/*");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new Exception("Weiterleitung ohne Ziel");
                u = new URL(new URL(u), loc).toString();
                continue;
            }
            if (code != 200) { c.disconnect(); throw new Exception("Server antwortet mit Fehler " + code); }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            c.disconnect();
            return out.toByteArray();
        }
        throw new Exception("Zu viele Weiterleitungen");
    }

    private void js(final String code) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() { web.evaluateJavascript(code, null); }
        });
    }

    private void toast(final String msg) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() { Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show(); }
        });
    }

    @Override
    protected void onDestroy() {
        try { if (sync != null) sync.stop(); } catch (Exception e) { }
        super.onDestroy();
    }

    private class Bridge {
        @JavascriptInterface public String syncPlatform() { return "Android"; }
        @JavascriptInterface public String syncDefaultName() { return Build.MANUFACTURER + " " + Build.MODEL; }
        @JavascriptInterface public void syncStart(final String name) { new Thread(new Runnable() { public void run() { sync.start(name); } }).start(); }
        @JavascriptInterface public String syncPeers() { return sync.peersJson(); }
        @JavascriptInterface public String syncAddress() { return sync.ownAddress(); }
        @JavascriptInterface public String syncAddresses() { return sync.ownAddressesJson(); }
        @JavascriptInterface public void syncPublishIndex(String json) { sync.putIndex(json); }
        @JavascriptInterface public void syncPublishBewerb(String id, String json) { sync.putBewerb(id, json); }
        @JavascriptInterface public String syncTakeIncoming() { return sync.takeIncoming(); }

        @JavascriptInterface
        public void download(final String id, final String url) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        byte[] data = httpGet(url);
                        String b64 = Base64.encodeToString(data, Base64.NO_WRAP);
                        int ch = 512 * 1024;
                        int total = Math.max(1, (b64.length() + ch - 1) / ch);
                        for (int i = 0; i < total; i++) {
                            String part = b64.substring(i * ch, Math.min(b64.length(), (i + 1) * ch));
                            js("window.onNativeChunk(" + JSONObject.quote(id) + "," + i + "," + total + ",'" + part + "')");
                        }
                    } catch (Exception e) {
                        String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                        js("window.onNativeDownloadError(" + JSONObject.quote(id) + "," + JSONObject.quote("Download fehlgeschlagen: " + msg) + ")");
                    }
                }
            }).start();
        }

        @JavascriptInterface
        public void saveFile(final String name, final String b64, final String mime) {
            try {
                byte[] data = Base64.decode(b64, Base64.DEFAULT);
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    v.put(MediaStore.Downloads.MIME_TYPE, mime);
                    v.put(MediaStore.Downloads.IS_PENDING, 1);
                    Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (u == null) throw new Exception("Downloads-Ordner nicht erreichbar");
                    OutputStream os = getContentResolver().openOutputStream(u);
                    os.write(data);
                    os.close();
                    v.clear();
                    v.put(MediaStore.Downloads.IS_PENDING, 0);
                    getContentResolver().update(u, v, null, null);
                } else {
                    File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                    dir.mkdirs();
                    FileOutputStream fo = new FileOutputStream(new File(dir, name));
                    fo.write(data);
                    fo.close();
                }
                toast("Gespeichert im Ordner „Download“: " + name);
            } catch (Exception e) {
                toast("Speichern nicht möglich (" + e.getMessage() + ") – bitte „Teilen“ verwenden");
            }
        }

        @JavascriptInterface
        public void shareFile(final String name, final String b64, final String mime) {
            try {
                byte[] data = Base64.decode(b64, Base64.DEFAULT);
                File f = PhotoProvider.shareFile(MainActivity.this, name);
                FileOutputStream fo = new FileOutputStream(f);
                fo.write(data);
                fo.close();
                final Uri u = Uri.parse("content://" + PhotoProvider.AUTHORITY + "/share/" + Uri.encode(f.getName()));
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        Intent i = new Intent(Intent.ACTION_SEND);
                        i.setType(mime);
                        i.putExtra(Intent.EXTRA_STREAM, u);
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(i, "Datei teilen"));
                    }
                });
            } catch (Exception e) {
                toast("Teilen nicht möglich: " + e.getMessage());
            }
        }

        @JavascriptInterface
        public void openUrl(final String url) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "Kein Browser gefunden", Toast.LENGTH_LONG).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void print(final String jobName) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    startPrint(jobName);
                }
            });
        }
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}

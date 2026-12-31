package com.local.watermark;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String HOST = "watermark.local";
    private static final String HOME = "https://" + HOST + "/index.html";
    private static final int PICK_IMAGES = 100;
    private static final int SAVE_FILE = 101;
    private static final long MAX_BYTES = 512L * 1024 * 1024;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private final SaveBridge saveBridge = new SaveBridge();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        web.setBackgroundColor(Color.rgb(245, 243, 239));
        web.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(web);
        web.requestApplyInsets();
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        web.addJavascriptInterface(saveBridge, "AndroidSave");
        web.setWebViewClient(new LocalClient());
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                                        FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("image/*");
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,
                        params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                try {
                    startActivityForResult(intent, PICK_IMAGES);
                } catch (ActivityNotFoundException | SecurityException e) {
                    fileCallback = null;
                    callback.onReceiveValue(null);
                    Toast.makeText(MainActivity.this, "无法打开图片选择器。", Toast.LENGTH_LONG).show();
                }
                return true;
            }
        });
        web.loadUrl(HOME);
    }

    private static boolean isHome(Uri uri) {
        return "https".equals(uri.getScheme()) && HOST.equals(uri.getHost())
                && uri.getPort() == -1 && "/index.html".equals(uri.getPath())
                && uri.getQuery() == null && uri.getUserInfo() == null;
    }

    private final class LocalClient extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return !isHome(request.getUrl());
        }

        @Override public WebResourceResponse shouldInterceptRequest(WebView view,
                                                                      WebResourceRequest request) {
            Uri uri = request.getUrl();
            String scheme = uri.getScheme();
            if ("blob".equals(scheme) || "data".equals(scheme) || "content".equals(scheme)) {
                return null;
            }
            if (!"https".equals(scheme) || !HOST.equals(uri.getHost()) || uri.getPort() != -1
                    || uri.getQuery() != null || uri.getUserInfo() != null) return blocked();
            String asset;
            String type;
            switch (uri.getPath() == null ? "" : uri.getPath()) {
                case "/index.html": asset = "index.html"; type = "text/html"; break;
                case "/watermark-assets.js": asset = "watermark-assets.js"; type = "text/javascript"; break;
                case "/android-adapter.js": asset = "android-adapter.js"; type = "text/javascript"; break;
                default: return blocked();
            }
            try {
                Map<String, String> headers = new HashMap<>();
                headers.put("Content-Security-Policy",
                        "default-src 'none'; script-src 'self' 'unsafe-inline'; "
                        + "style-src 'self' 'unsafe-inline'; img-src 'self' data: blob: content:; "
                        + "connect-src blob:; frame-src 'none'; object-src 'none'; base-uri 'none'");
                headers.put("Cache-Control", "no-store");
                headers.put("X-Content-Type-Options", "nosniff");
                return new WebResourceResponse(type, "UTF-8", 200, "OK", headers,
                        getAssets().open(asset));
            } catch (IOException e) {
                return blocked();
            }
        }
    }

    private static WebResourceResponse blocked() {
        return new WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden",
                new HashMap<>(), new ByteArrayInputStream(new byte[0]));
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PICK_IMAGES) {
            ValueCallback<Uri[]> callback = fileCallback;
            fileCallback = null;
            if (callback == null) return;
            if (resultCode != RESULT_OK || data == null) { callback.onReceiveValue(null); return; }
            ClipData clip = data.getClipData();
            if (clip != null) {
                Uri[] uris = new Uri[clip.getItemCount()];
                for (int i = 0; i < uris.length; i++) uris[i] = clip.getItemAt(i).getUri();
                callback.onReceiveValue(uris);
            } else {
                Uri uri = data.getData();
                callback.onReceiveValue(uri == null ? null : new Uri[]{uri});
            }
        } else if (requestCode == SAVE_FILE) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) {
                saveBridge.cancel("已取消保存。");
                return;
            }
            Uri destination = data.getData();
            io.execute(() -> saveBridge.writeDestination(destination));
        }
    }

    private void notifyPage(String message) {
        main.post(() -> {
            if (web != null) web.evaluateJavascript("window.androidSaveResult("
                    + JSONObject.quote(message) + ")", null);
        });
    }

    public final class SaveBridge {
        private File temporary;
        private FileOutputStream stream;
        private long bytes;
        private boolean awaitingDestination;

        @JavascriptInterface public synchronized String begin(String name, String mime) {
            if (temporary != null) return "已有保存操作进行中。";
            if (!("image/png".equals(mime) || "image/jpeg".equals(mime)
                    || "application/zip".equals(mime))) return "不支持该文件格式。";
            try {
                temporary = File.createTempFile("watermark-export-", ".tmp", getCacheDir());
                stream = new FileOutputStream(temporary);
                bytes = 0;
                awaitingDestination = false;
                return "";
            } catch (IOException e) {
                clear();
                return "无法创建临时文件，请检查存储空间。";
            }
        }

        @JavascriptInterface public synchronized String append(String encoded) {
            if (stream == null || encoded == null || encoded.length() > 200000) return "保存数据无效。";
            try {
                byte[] chunk = Base64.decode(encoded, Base64.NO_WRAP);
                if (bytes + chunk.length > MAX_BYTES) { clear(); return "文件超过 512 MB 上限。"; }
                stream.write(chunk);
                bytes += chunk.length;
                return "";
            } catch (IllegalArgumentException | IOException e) {
                clear();
                return "写入临时文件失败，请检查存储空间。";
            }
        }

        @JavascriptInterface public synchronized String finish(String name, String mime) {
            if (stream == null || bytes == 0) { clear(); return "没有可保存的数据。"; }
            if (!("image/png".equals(mime) || "image/jpeg".equals(mime)
                    || "application/zip".equals(mime))) { clear(); return "不支持该文件格式。"; }
            try {
                stream.close();
                stream = null;
            } catch (IOException e) { clear(); return "无法完成临时文件写入。"; }
            awaitingDestination = true;
            String safeName = name == null ? "watermark" : name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
            if (safeName.length() > 120) safeName = safeName.substring(safeName.length() - 120);
            String finalName = safeName;
            main.post(() -> {
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType(mime);
                intent.putExtra(Intent.EXTRA_TITLE, finalName);
                try { startActivityForResult(intent, SAVE_FILE); }
                catch (ActivityNotFoundException | SecurityException e) { cancel("无法打开系统保存窗口。"); }
            });
            return "";
        }

        @JavascriptInterface public synchronized void abort() { clear(); }

        synchronized void cancel(String message) {
            clear();
            notifyPage(message);
        }

        void writeDestination(Uri destination) {
            File source;
            synchronized (this) {
                if (!awaitingDestination || temporary == null) { notifyPage("保存已中断，请重试。"); return; }
                source = temporary;
            }
            try (InputStream input = new FileInputStream(source);
                 OutputStream output = getContentResolver().openOutputStream(destination, "w")) {
                if (output == null) throw new IOException("No output stream");
                byte[] buffer = new byte[65536];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                output.flush();
            } catch (IOException | RuntimeException e) {
                synchronized (this) { clear(); }
                notifyPage("保存失败，所选位置可能不可写或空间不足，请重新生成并重试。");
                return;
            }
            synchronized (this) { clear(); }
            notifyPage("文件已写入所选位置。可在系统文件或相册中查看。");
        }

        private void clear() {
            if (stream != null) try { stream.close(); } catch (IOException ignored) { }
            stream = null;
            if (temporary != null && temporary.exists() && !temporary.delete()) {
                android.util.Log.w("Watermark", "临时文件删除失败");
            }
            temporary = null;
            awaitingDestination = false;
            bytes = 0;
        }
    }

    @Override public void onBackPressed() {
        web.evaluateJavascript("(function(){const d=document.querySelector('dialog[open]');"
                + "if(d){if(d.id==='batchDialog')return true;"
                + "const b=d.querySelector('#deleteCancel,#closePicker,#closeLibrary');"
                + "if(b)b.click();else d.close();return true;}return false;})()",
                value -> { if (!"true".equals(value)) finish(); });
    }

    @Override protected void onDestroy() {
        if (fileCallback != null) { fileCallback.onReceiveValue(null); fileCallback = null; }
        if (isFinishing()) saveBridge.abort();
        io.shutdown();
        if (web != null) { web.removeJavascriptInterface("AndroidSave"); web.destroy(); web = null; }
        super.onDestroy();
    }
}

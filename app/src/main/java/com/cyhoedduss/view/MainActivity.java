package com.cyhoedduss.view;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.os.Environment;
import android.provider.MediaStore;
import android.widget.Toast;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import android.content.Intent;
import android.net.Uri;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {
    private static final int PICK = 1;
    private WebView web;
    private ValueCallback<Uri[]> pending;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        applyDarkBars();
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        web.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb,
                    FileChooserParams params) {
                if (pending != null) pending.onReceiveValue(null);
                pending = cb;
                boolean images = true;
                for (String t : params.getAcceptTypes()) {
                    if (!t.startsWith("image/")) images = false;
                }
                Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
                pick.addCategory(Intent.CATEGORY_OPENABLE);
                pick.setType(images ? "image/*" : "*/*");
                pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,
                        params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                try {
                    startActivityForResult(Intent.createChooser(pick, "Pilih file"), PICK);
                } catch (Exception e) {
                    pending = null;
                    return false;
                }
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (isLocal(u)) {
                    String path = u.getPath();
                    if (path != null && (path.startsWith("/api/file/") || path.startsWith("/api/outputs/"))) {
                        save(u);
                        return true;
                    }
                    return false;
                }
                String sc = u.getScheme();
                if (r.hasGesture() && ("http".equals(sc) || "https".equals(sc))) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, u));
                    } catch (Exception ignored) { }
                }
                return true;
            }
        });
        web.setDownloadListener((url, userAgent, contentDisposition, mimetype, contentLength) -> {
            Uri u = Uri.parse(url);
            if (isLocal(u)) save(u);
        });
        setContentView(web);
        if (!open(getIntent())) {
            web.loadData("Buka Web Chat dari MNEMOS.", "text/plain; charset=utf-8", "utf-8");
        }
    }

    // Simpan file ke folder unduhan di dalam storage kerja MNEMOS / SOLUS
    private void save(final Uri u) {
        new Thread(() -> {
            String msg = "Gagal menyimpan file";
            ContentResolver cr = getContentResolver();
            Uri item = null;
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(u.toString()).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(5000);
                c.setReadTimeout(15000);
                if (c.getResponseCode() != 200) throw new java.io.IOException("HTTP");
                String reqPath = u.getPath();
                boolean isSolus = reqPath != null && reqPath.startsWith("/api/outputs/");
                String subDir = isSolus ? "cyhoedduss-solus/unduhan" : "cyhoedduss-storage/unduhan";
                String name = u.getLastPathSegment();
                if (name != null) name = name.substring(name.lastIndexOf('/') + 1).trim();
                if (name == null || name.isEmpty()) name = "file";
                String mime = c.getContentType();
                if (mime == null || mime.trim().isEmpty()) mime = "application/octet-stream";
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(MediaStore.Downloads.MIME_TYPE, mime);
                v.put(MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/" + subDir);
                item = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (item == null) throw new java.io.IOException("MediaStore");
                try (InputStream in = c.getInputStream();
                        OutputStream out = cr.openOutputStream(item)) {
                    if (out == null) throw new java.io.IOException("Stream");
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                msg = "Tersimpan di Download/" + subDir;
            } catch (Exception e) {
                if (item != null) cr.delete(item, null, null);
            } finally {
                if (c != null) c.disconnect();
            }
            final String text = msg;
            runOnUiThread(() ->
                    Toast.makeText(this, text, Toast.LENGTH_SHORT).show());
        }).start();
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else moveTaskToBack(true);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK || pending == null) return;
        Uri[] uris = null;
        if (result == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                uris = new Uri[data.getClipData().getItemCount()];
                for (int i = 0; i < uris.length; i++) {
                    uris[i] = data.getClipData().getItemAt(i).getUri();
                }
            } else if (data.getData() != null) {
                uris = new Uri[] { data.getData() };
            }
        }
        pending.onReceiveValue(uris);
        pending = null;
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        open(i);
    }

    private void applyDarkBars() {
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(Color.BLACK);
        w.setNavigationBarColor(Color.BLACK);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            w.setNavigationBarContrastEnforced(false);
        }
        View decor = w.getDecorView();
        decor.setBackgroundColor(Color.BLACK);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                c.setSystemBarsAppearance(0,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
        } else {
            int flags = decor.getSystemUiVisibility();
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            decor.setSystemUiVisibility(flags);
        }
    }

    private static boolean isLocal(Uri u) {
        return u != null && "http".equals(u.getScheme()) && "127.0.0.1".equals(u.getHost());
    }

    private boolean open(Intent i) {
        Uri u = i == null ? null : i.getData();
        if (!isLocal(u)) return false;
        web.loadUrl(u.toString());
        return true;
    }
}

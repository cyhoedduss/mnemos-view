package com.cyhoedduss.view;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final int PICK = 1;
    private static final int VOICE = 2;
    private WebView web;
    private ValueCallback<Uri[]> pending;
    private volatile boolean currentPageLocal = false;
    private TextToSpeech tts;
    private volatile boolean ttsReady = false;
    private boolean ttsInitializing = false;
    private String preferredVoiceName = "";
    private String appliedLang = "";
    private String appliedVoice = "";
    private float appliedRate = -1.0f;
    private float appliedPitch = -1.0f;
    private String pendingSpeakText = null;
    private String pendingSpeakLang = "id-ID";
    private float pendingSpeakRate = 1.0f;
    private float pendingSpeakPitch = 1.0f;
    private int pendingSpeakQueue = TextToSpeech.QUEUE_FLUSH;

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
        web.addJavascriptInterface(new VoiceBridge(), "MnemosVoice");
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
            public void onPageStarted(WebView v, String url, Bitmap favicon) {
                currentPageLocal = isLocalUrl(url);
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                currentPageLocal = isLocalUrl(url);
            }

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
            currentPageLocal = false;
            web.loadData("Buka Web Chat dari MNEMOS.", "text/plain; charset=utf-8", "utf-8");
        }
    }

    private class VoiceBridge {
        @JavascriptInterface
        public boolean available() {
            if (!currentPageLocal) return false;
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            return intent.resolveActivity(getPackageManager()) != null;
        }

        @JavascriptInterface
        public void listen() {
            listen("id-ID");
        }

        @JavascriptInterface
        public void listen(final String lang) {
            runOnUiThread(() -> {
                if (web == null || !isLocalUrl(web.getUrl())) return;
                String targetLang = (lang == null || lang.trim().isEmpty()) ? "id-ID" : lang.trim();
                Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, targetLang);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, targetLang);
                intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Bicara sekarang...");
                try {
                    startActivityForResult(intent, VOICE);
                } catch (ActivityNotFoundException e) {
                    emitVoiceEvent("error", "Layanan suara tidak tersedia di perangkat ini.");
                } catch (Exception e) {
                    emitVoiceEvent("error", "Gagal membuka dialog suara.");
                }
            });
        }

        @JavascriptInterface
        public void speak(final String text) {
            speak(text, "id-ID", 1.0, 1.0);
        }

        @JavascriptInterface
        public void speak(final String text, final String lang, final double rate, final double pitch) {
            speakWithMode(text, lang, rate, pitch, TextToSpeech.QUEUE_FLUSH);
        }

        @JavascriptInterface
        public void enqueueSpeak(final String text) {
            speakWithMode(text, "id-ID", 1.0, 1.0, TextToSpeech.QUEUE_ADD);
        }

        @JavascriptInterface
        public void enqueueSpeak(final String text, final String lang, final double rate, final double pitch) {
            speakWithMode(text, lang, rate, pitch, TextToSpeech.QUEUE_ADD);
        }

        private void speakWithMode(final String text, final String lang, final double rate, final double pitch, final int queueMode) {
            runOnUiThread(() -> {
                if (web == null || !isLocalUrl(web.getUrl())) return;
                if (text == null || text.trim().isEmpty()) return;
                String targetLang = (lang == null || lang.trim().isEmpty()) ? "id-ID" : lang.trim();
                float clampedRate = clamp((float) rate, 0.5f, 2.0f);
                float clampedPitch = clamp((float) pitch, 0.5f, 2.0f);
                if (!ttsReady) {
                    if (queueMode == TextToSpeech.QUEUE_ADD && pendingSpeakText != null) {
                        pendingSpeakText = pendingSpeakText + " " + text;
                    } else {
                        pendingSpeakText = text;
                        pendingSpeakQueue = queueMode;
                    }
                    pendingSpeakLang = targetLang;
                    pendingSpeakRate = clampedRate;
                    pendingSpeakPitch = clampedPitch;
                    ensureTts();
                    return;
                }
                speakNow(text, targetLang, clampedRate, clampedPitch, queueMode);
            });
        }

        @JavascriptInterface
        public void stopSpeak() {
            runOnUiThread(() -> {
                if (web == null || !isLocalUrl(web.getUrl())) return;
                pendingSpeakText = null;
                if (tts != null) tts.stop();
            });
        }

        @JavascriptInterface
        public void setVoice(final String name) {
            runOnUiThread(() -> {
                if (web == null || !isLocalUrl(web.getUrl())) return;
                preferredVoiceName = name == null ? "" : name.trim();
                if (tts != null && ttsReady) applyPreferredVoice();
            });
        }

        @JavascriptInterface
        public String listVoices(final String lang) {
            if (!currentPageLocal) return "[]";
            if (!ttsReady || tts == null) {
                runOnUiThread(MainActivity.this::ensureTts);
                return "[]";
            }
            String filter = lang == null ? "" : lang.trim().toLowerCase(Locale.ROOT).replace('_', '-');
            String filterPrefix = filter.contains("-") ? filter.split("-", 2)[0] : filter;
            JSONArray out = new JSONArray();
            try {
                Set<Voice> voices = tts.getVoices();
                if (voices != null) {
                    for (Voice v : voices) {
                        Locale loc = v.getLocale();
                        String tag = loc == null ? "" : loc.toLanguageTag();
                        String tagLow = tag.toLowerCase(Locale.ROOT);
                        if (!filterPrefix.isEmpty()
                                && !tagLow.equals(filter)
                                && !tagLow.startsWith(filterPrefix + "-")
                                && !tagLow.equals(filterPrefix)) {
                            continue;
                        }
                        JSONObject item = new JSONObject();
                        item.put("name", v.getName());
                        item.put("locale", tag);
                        item.put("network", v.isNetworkConnectionRequired());
                        out.put(item);
                    }
                }
            } catch (Exception ignored) { }
            return out.toString();
        }
    }

    private void ensureTts() {
        if (ttsReady || ttsInitializing) return;
        ttsInitializing = true;
        tts = new TextToSpeech(this, status -> runOnUiThread(() -> {
            ttsInitializing = false;
            if (status == TextToSpeech.SUCCESS && tts != null) {
                ttsReady = true;
                applyPreferredVoice();
                emitVoiceEvent("tts_ready", "");
                if (pendingSpeakText != null) {
                    String t = pendingSpeakText;
                    pendingSpeakText = null;
                    int qm = pendingSpeakQueue;
                    pendingSpeakQueue = TextToSpeech.QUEUE_FLUSH;
                    speakNow(t, pendingSpeakLang, pendingSpeakRate, pendingSpeakPitch, qm);
                }
            } else {
                ttsReady = false;
                pendingSpeakText = null;
                emitVoiceEvent("error", "Mesin TTS Android tidak siap.");
            }
        }));
    }

    private void speakNow(String text, String langTag, float rate, float pitch, int queueMode) {
        if (tts == null || !ttsReady) return;
        try {
            if (!langTag.equals(appliedLang)) {
                tts.setLanguage(Locale.forLanguageTag(langTag));
                appliedLang = langTag;
                appliedVoice = "";
            }
            if (!preferredVoiceName.isEmpty() && !preferredVoiceName.equals(appliedVoice)) {
                applyPreferredVoice();
            }
            if (Math.abs(rate - appliedRate) > 0.001f) {
                tts.setSpeechRate(rate);
                appliedRate = rate;
            }
            if (Math.abs(pitch - appliedPitch) > 0.001f) {
                tts.setPitch(pitch);
                appliedPitch = pitch;
            }
            tts.speak(text, queueMode, null, "mnemos_tts_" + System.nanoTime());
        } catch (Exception e) {
            emitVoiceEvent("error", "Gagal memutar suara.");
        }
    }

    private void applyPreferredVoice() {
        if (tts == null || !ttsReady || preferredVoiceName.isEmpty()) return;
        try {
            Set<Voice> voices = tts.getVoices();
            if (voices == null) return;
            for (Voice v : voices) {
                if (preferredVoiceName.equals(v.getName())) {
                    tts.setVoice(v);
                    appliedVoice = preferredVoiceName;
                    return;
                }
            }
        } catch (Exception ignored) { }
    }

    private static float clamp(float val, float min, float max) {
        if (Float.isNaN(val)) return 1.0f;
        return Math.max(min, Math.min(max, val));
    }

    private void emitVoiceEvent(String type, String text) {
        if (web == null || !isLocalUrl(web.getUrl())) return;
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", type);
            if (text != null && !text.isEmpty()) {
                obj.put("text", text);
            }
            String js = "window.__mnemosVoiceEvent && window.__mnemosVoiceEvent(" + obj.toString() + ");";
            web.evaluateJavascript(js, null);
        } catch (Exception ignored) { }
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
        if (web != null && web.canGoBack()) web.goBack();
        else moveTaskToBack(true);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == VOICE) {
            if (result == RESULT_OK && data != null) {
                ArrayList<String> matches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                String spoken = (matches != null && !matches.isEmpty()) ? matches.get(0) : "";
                if (spoken != null && !spoken.trim().isEmpty()) {
                    emitVoiceEvent("result", spoken.trim());
                } else {
                    emitVoiceEvent("cancel", "");
                }
            } else {
                emitVoiceEvent("cancel", "");
            }
            return;
        }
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

    @Override
    protected void onDestroy() {
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
            ttsReady = false;
        }
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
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

    private static boolean isLocalUrl(String url) {
        return url != null && isLocal(Uri.parse(url));
    }

    private boolean open(Intent i) {
        Uri u = i == null ? null : i.getData();
        if (!isLocal(u)) return false;
        currentPageLocal = true;
        web.loadUrl(u.toString());
        return true;
    }
}

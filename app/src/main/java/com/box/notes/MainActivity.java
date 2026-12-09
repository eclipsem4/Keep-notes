package com.box.notes;

import android.Manifest;
import android.annotation.TargetApi;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.speech.RecognizerIntent;
import android.util.Base64;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;

public class MainActivity extends Activity {
    private WebView web;
    private String pendingLaunch = "";

    private void js(final String code) {
        runOnUiThread(new Runnable() { public void run() { if (web != null) web.evaluateJavascript(code, null); } });
    }

    /** Called from the page: BoxNative.save(name, mime, base64). Saves PNG/JPG to Pictures/BOX and PDF to Downloads/BOX. */
    class Bridge {
        @JavascriptInterface
        public boolean save(String name, String mime, String b64) {
            try {
                byte[] data = Base64.decode(b64, Base64.DEFAULT);
                boolean img = mime != null && mime.startsWith("image/");
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                    v.put(MediaStore.MediaColumns.RELATIVE_PATH,
                            (img ? Environment.DIRECTORY_PICTURES : Environment.DIRECTORY_DOWNLOADS) + "/KeepIdeas");
                    Uri col = img ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                                  : MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                    Uri u = getContentResolver().insert(col, v);
                    if (u == null) return say("Could not save the file");
                    OutputStream os = getContentResolver().openOutputStream(u);
                    os.write(data);
                    os.close();
                } else {
                    if (Build.VERSION.SDK_INT >= 23
                            && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 7);
                        return say("Allow storage access, then press Save again");
                    }
                    File dir = new File(Environment.getExternalStoragePublicDirectory(
                            img ? Environment.DIRECTORY_PICTURES : Environment.DIRECTORY_DOWNLOADS), "KeepIdeas");
                    dir.mkdirs();
                    File f = new File(dir, name);
                    FileOutputStream fo = new FileOutputStream(f);
                    fo.write(data);
                    fo.close();
                    sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(f)));
                }
                return true;
            } catch (Exception e) {
                return say("Save failed: " + e.getMessage());
            }
        }


        /** Which phone features this app can use, e.g. "voice,remind,bio". */
        @JavascriptInterface
        public String caps() {
            String c = "voice,remind,widget";
            PackageManager pm = getPackageManager();
            if (Build.VERSION.SDK_INT >= 28 && (pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
                    || pm.hasSystemFeature("android.hardware.biometrics.face")
                    || pm.hasSystemFeature("android.hardware.biometrics.iris"))) c += ",bio";
            return c;
        }

        /** Schedule a notification for a page. */
        @JavascriptInterface
        public boolean remind(String id, String title, double when) {
            try {
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    runOnUiThread(new Runnable() { public void run() {
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 9); } });
                }
                AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, (long) when, reminderIntent(id, title));
                return true;
            } catch (Exception e) {
                return say("Could not set the reminder");
            }
        }

        @JavascriptInterface
        public void cancelRemind(String id) {
            try {
                AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
                am.cancel(reminderIntent(id, ""));
            } catch (Exception ignored) { }
        }

        /** Speak to write: opens the phone's voice recogniser, result comes back to window.__voice(text). */
        @JavascriptInterface
        public void voice() {
            runOnUiThread(new Runnable() { public void run() {
                try {
                    Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                    i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to write");
                    startActivityForResult(i, 11);
                } catch (Exception e) {
                    say("Voice typing is not available on this phone");
                }
            } });
        }

        /** Fingerprint / face prompt, answer comes back to window.__bio(true|false). */
        @JavascriptInterface
        public void bio() {
            runOnUiThread(new Runnable() { public void run() {
                if (Build.VERSION.SDK_INT < 28) { js("window.__bio&&window.__bio(false)"); return; }
                try { bioPrompt(); } catch (Exception e) { js("window.__bio&&window.__bio(false)"); }
            } });
        }

        /** What the widget or a notification asked for ("new" or "open:<id>"), read once. */
        @JavascriptInterface
        public String launch() {
            String a = pendingLaunch;
            pendingLaunch = "";
            return a;
        }

        private boolean say(final String m) {
            runOnUiThread(new Runnable() {
                public void run() { Toast.makeText(MainActivity.this, m, Toast.LENGTH_LONG).show(); }
            });
            return false;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.parseColor("#E9D3EA"));
        getWindow().setNavigationBarColor(Color.parseColor("#1B1620"));

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#1B1620"));
        web.setLayerType(View.LAYER_TYPE_HARDWARE, null);   // GPU-composited = smoother animations
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);          // keeps your notes (localStorage)
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);

        web.addJavascriptInterface(new Bridge(), "BoxNative");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("file".equals(u.getScheme())) return false;
                startActivity(new Intent(Intent.ACTION_VIEW, u));
                return true;
            }
        });
        String a0 = getIntent().getStringExtra("action");
        if (a0 != null) pendingLaunch = a0;
        web.loadUrl("file:///android_asset/index.html");
    }


    private PendingIntent reminderIntent(String id, String title) {
        Intent i = new Intent(this, ReminderReceiver.class);
        i.putExtra("id", id);
        i.putExtra("t", title);
        return PendingIntent.getBroadcast(this, id.hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @TargetApi(28)
    private void bioPrompt() {
        android.hardware.biometrics.BiometricPrompt p = new android.hardware.biometrics.BiometricPrompt.Builder(this)
                .setTitle("Unlock page")
                .setNegativeButton("Use PIN", getMainExecutor(), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) { js("window.__bio&&window.__bio(false)"); }
                }).build();
        p.authenticate(new android.os.CancellationSignal(), getMainExecutor(),
                new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(android.hardware.biometrics.BiometricPrompt.AuthenticationResult r) {
                        js("window.__bio&&window.__bio(true)");
                    }
                    @Override
                    public void onAuthenticationError(int code, CharSequence msg) {
                        js("window.__bio&&window.__bio(false)");
                    }
                });
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 11 && res == RESULT_OK && data != null) {
            ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (r != null && !r.isEmpty()) js("window.__voice&&window.__voice(" + JSONObject.quote(r.get(0)) + ")");
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String a = intent.getStringExtra("action");
        if (a != null && a.length() > 0) {
            pendingLaunch = a;
            js("window.__launch&&window.__launch()");
        }
    }

    @Override
    public void onBackPressed() {
        // Let the app close sheets / go back a screen first; exit only from Home.
        web.evaluateJavascript(
            "(function(){return window.__boxBack?window.__boxBack():false})()",
            value -> { if (!"true".equals(value)) finish(); });
    }

    @Override
    protected void onPause() {
        web.evaluateJavascript("window.dispatchEvent(new Event('pagehide'))", null);
        web.onPause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
    }
}

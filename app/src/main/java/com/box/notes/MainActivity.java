package com.box.notes;

import android.Manifest;
import android.annotation.TargetApi;
import android.app.Activity;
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
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;

public class MainActivity extends Activity {
    private WebView web;
    private String pendingLaunch = "";
    private ValueCallback<Uri[]> fileCb;
    private Uri scanUri;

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
                Reminders.set(MainActivity.this, id, title, (long) when);
                return true;
            } catch (Exception e) {
                return say("Could not set the reminder");
            }
        }

        @JavascriptInterface
        public void cancelRemind(String id) {
            try { Reminders.cancel(MainActivity.this, id); } catch (Exception ignored) { }
        }

        /** Daily writing reminder at hour:minute, or off. */
        @JavascriptInterface
        public boolean daily(boolean on, int hour, int minute) {
            try {
                if (on && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    runOnUiThread(new Runnable() { public void run() {
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 9); } });
                }
                Reminders.daily(MainActivity.this, on, hour, minute);
                return true;
            } catch (Exception e) {
                return say("Could not set the daily reminder");
            }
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


        /** Scan text from a photo: camera or gallery, then on-device text recognition. Answer goes to window.__scan(text). */
        @JavascriptInterface
        public void scan() {
            runOnUiThread(new Runnable() { public void run() {
                try {
                    Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
                    pick.setType("image/*");
                    Intent chooser = Intent.createChooser(pick, "Scan text from");
                    scanUri = null;
                    if (Build.VERSION.SDK_INT >= 29) {
                        ContentValues v = new ContentValues();
                        v.put(MediaStore.MediaColumns.DISPLAY_NAME, "scan-" + System.currentTimeMillis() + ".jpg");
                        v.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
                        v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/KeepIdeas");
                        scanUri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                        if (scanUri != null) {
                            Intent cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                            cam.putExtra(MediaStore.EXTRA_OUTPUT, scanUri);
                            chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{cam});
                        }
                    }
                    startActivityForResult(chooser, 31);
                } catch (Exception e) {
                    say("Could not open the camera or gallery");
                    js("window.__scan&&window.__scan('')");
                }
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
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest r) {
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            pendingPerm = r;
                            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 41);
                        } else {
                            r.grant(r.getResources());
                        }
                    }
                });
            }
            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                try {
                    startActivityForResult(p.createIntent(), 21);
                } catch (Exception e) {
                    fileCb = null;
                    cb.onReceiveValue(null);
                    return false;
                }
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("file".equals(u.getScheme())) return false;
                startActivity(new Intent(Intent.ACTION_VIEW, u));
                return true;
            }
        });
        readIntent(getIntent());
        web.loadUrl("file:///android_asset/index.html");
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


    private void dropScanUri() {
        if (scanUri != null) {
            try { getContentResolver().delete(scanUri, null, null); } catch (Exception ignored) { }
            scanUri = null;
        }
    }

    private void recognise(final Uri u) {
        try {
            final InputImage img = InputImage.fromFilePath(this, u);
            final TextRecognizer latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            final TextRecognizer deva = TextRecognition.getClient(new DevanagariTextRecognizerOptions.Builder().build());
            latin.process(img).addOnCompleteListener(new com.google.android.gms.tasks.OnCompleteListener<com.google.mlkit.vision.text.Text>() {
                @Override
                public void onComplete(com.google.android.gms.tasks.Task<com.google.mlkit.vision.text.Text> t1) {
                    final String a = t1.isSuccessful() ? t1.getResult().getText() : "";
                    deva.process(img).addOnCompleteListener(new com.google.android.gms.tasks.OnCompleteListener<com.google.mlkit.vision.text.Text>() {
                        @Override
                        public void onComplete(com.google.android.gms.tasks.Task<com.google.mlkit.vision.text.Text> t2) {
                            String b = t2.isSuccessful() ? t2.getResult().getText() : "";
                            String best = b.trim().length() > a.trim().length() ? b : a;
                            js("window.__scan&&window.__scan(" + JSONObject.quote(best) + ")");
                            latin.close();
                            deva.close();
                        }
                    });
                }
            });
        } catch (Exception e) {
            js("window.__scan&&window.__scan('')");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 21) {
            if (fileCb != null) {
                fileCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
                fileCb = null;
            }
            return;
        }
        if (req == 31) {
            Uri u = null;
            if (res == RESULT_OK) {
                if (data != null && data.getData() != null) { u = data.getData(); dropScanUri(); }
                else u = scanUri;
            } else {
                dropScanUri();
            }
            if (u == null) { js("window.__scan&&window.__scan('')"); return; }
            scanUri = null;
            recognise(u);
            return;
        }
        if (req == 11 && res == RESULT_OK && data != null) {
            ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (r != null && !r.isEmpty()) js("window.__voice&&window.__voice(" + JSONObject.quote(r.get(0)) + ")");
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readIntent(intent);
        if (pendingLaunch.length() > 0) js("window.__launch&&window.__launch()");
    }

    /** Turns a widget tap, a notification tap or "Share to Keep Ideas" into a launch action for the page. */
    private PermissionRequest pendingPerm;

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == 41 && pendingPerm != null) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) pendingPerm.grant(pendingPerm.getResources());
            else pendingPerm.deny();
            pendingPerm = null;
        }
    }

    private void readIntent(Intent in) {
        if (in == null) return;
        if (Intent.ACTION_SEND.equals(in.getAction())) {
            CharSequence t = in.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (t != null && t.length() > 0) pendingLaunch = "share:" + t;
            return;
        }
        String a = in.getStringExtra("action");
        if (a != null && a.length() > 0) pendingLaunch = a;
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

package app.bowl.timer;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Insets;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PowerManager;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import org.json.JSONException;
import org.json.JSONObject;

/** The screen: shows the page in web/ from inside the app. The sound and the files are handled natively. */
public class MainActivity extends Activity {
    static final int EXPORT = 1, IMPORT = 2, CHOOSE = 3, SOURCE = 4;
    private WebView web;
    private boolean visible;
    private HandlerThread filesThread;
    private Handler files;
    private volatile AudioTrack preview;
    private volatile Object wanted;      // the preview asked for last
    private final Runnable backup = new Runnable() { @Override public void run() { Store.backup(getApplicationContext()); tell("nativeBackup"); } };
    private final Runnable onChange = new Runnable() { @Override public void run() { tell("nativeChanged"); } };
    private final Updater.Screen updates = new Updater.Screen() {
        @Override public void update(String text, boolean busy) { tell("nativeUpdate", text, busy); }
        @Override public boolean ask(Intent question) { if (!visible) return false; startActivity(question); return true; }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        filesThread = new HandlerThread("files");
        filesThread.start();
        files = new Handler(filesThread.getLooper());
        Player.wakeUp(this);
        files.postDelayed(backup, 5000);
        final FrameLayout box = new FrameLayout(this);
        web = new WebView(this);
        web.setBackgroundColor(getColor(R.color.bg));
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setHapticFeedbackEnabled(false);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setTextZoom(100);
        web.setWebViewClient(new WebViewClient() {
            // Android may take the page's memory while the screen is off. Without this, it would take the whole app and the sit with it.
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                box.removeView(v);
                v.destroy();
                web = null;
                if (visible) recreate(); else finish();
                return true;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }  // the page never leaves itself
        });
        web.addJavascriptInterface(new Bridge(), "Native");
        box.addView(web, new FrameLayout.LayoutParams(-1, -1));
        box.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets w) {
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    Insets i = w.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    v.setPadding(i.left, i.top, i.right, i.bottom);
                    return WindowInsets.CONSUMED;
                }
                v.setPadding(w.getSystemWindowInsetLeft(), w.getSystemWindowInsetTop(), w.getSystemWindowInsetRight(), w.getSystemWindowInsetBottom());
                return w.consumeSystemWindowInsets();
            }
        });
        setContentView(box);
        web.loadUrl("file:///android_asset/index.html");
        if (Store.read(this, "asked").isEmpty() && !unlimited()) { Store.write(this, "asked", "1"); askUnlimited(); }   // once; later it is in Settings
    }

    @Override protected void onStart() { super.onStart(); visible = true; if (web != null) web.onResume(); Player.listener = onChange; tell("nativeChanged"); tell("nativeBackup");
        Updater.screen = updates;
        Intent question = Updater.question();
        if (question != null) startActivity(question);
    }
    @Override protected void onStop() { visible = false; stopPreview(); if (web != null) web.onPause(); super.onStop(); }

    @Override protected void onDestroy() {
        if (Player.listener == onChange) Player.listener = null;
        if (Updater.screen == updates) Updater.screen = null;
        filesThread.quitSafely();
        if (web != null) web.destroy();
        web = null;
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (web == null) return;
        web.evaluateJavascript("window.nativeBack?nativeBack():false", new ValueCallback<String>() {
            @Override public void onReceiveValue(String v) { if (!"true".equals(v)) moveTaskToBack(true); }
        });
    }

    private boolean unlimited() { return getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()); }

    private void askUnlimited() {
        runOnUiThread(new Runnable() { @Override public void run() {
            try { startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))); }
            catch (RuntimeException e) {
                showAppInfo();
            }
        } });
    }

    private void showAppInfo() {
        runOnUiThread(new Runnable() { @Override public void run() {
            try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); }
            catch (RuntimeException e) { tell("nativeSay", "Open the phone's settings for this app."); }
        } });
    }

    private void tell(final String fn, final Object... args) {
        runOnUiThread(new Runnable() { @Override public void run() {
            if (web == null) return;
            StringBuilder s = new StringBuilder("window." + fn + "&&" + fn + "(");
            for (int i = 0; i < args.length; i++) s.append(i > 0 ? "," : "").append(args[i] instanceof String ? JSONObject.quote((String) args[i]) : String.valueOf(args[i]));
            web.evaluateJavascript(s.append(")").toString(), null);
        } });
    }

    private void stopPreview() { wanted = null; }

    /** Waits, but no longer than the preview is wanted. */
    private void until(Object mine, int ms) throws InterruptedException { for (; ms > 0 && wanted == mine; ms -= 30) Thread.sleep(30); }

    private void pick(final String action, final int code, final String name) {
        runOnUiThread(new Runnable() { @Override public void run() {
            Intent i = new Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType(code == IMPORT ? "*/*" : "application/json");
            if (name != null) i.putExtra(Intent.EXTRA_TITLE, name);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            try { startActivityForResult(i, code); } catch (RuntimeException e) { tell("nativeSay", "This phone has no file picker."); }
        } });
    }

    @Override protected void onActivityResult(final int code, int result, final Intent data) {
        if (code == SOURCE) { if (getPackageManager().canRequestPackageInstalls()) Updater.start(getApplicationContext()); return; }
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        final Uri u = data.getData();
        final Context c = getApplicationContext();
        files.post(new Runnable() { @Override public void run() {
            try {
                if (code == EXPORT) { Store.put(c.getContentResolver(), u, Store.bundle(c)); tell("nativeSay", "Exported."); }
                else if (code == IMPORT) tell("nativeImport", Store.get(c.getContentResolver(), u));
                else if (code == CHOOSE) {
                    c.getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    Store.put(c.getContentResolver(), u, Store.bundle(c));
                    JSONObject st = Store.obj(Store.read(c, "backup"));
                    st.put("own", u.toString()).put("ownOk", true).put("ownName", place(u)).put("at", System.currentTimeMillis());
                    Store.write(c, "backup", st.toString());
                    tell("nativeBackup");
                    tell("nativeSay", "Your history will be copied there too.");
                }
            } catch (Exception e) {
                Log.e("timer", "file " + code, e);
                tell("nativeSay", code == IMPORT ? "That file could not be read." : code == CHOOSE ? "That place does not allow automatic copies. Try another." : "The export did not work.");
            }
        } });
    }

    private String place(Uri u) {
        String name = "";
        try (Cursor q = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (q != null && q.moveToFirst() && !q.isNull(0)) name = q.getString(0);
        } catch (RuntimeException e) { /* a name is only nice to have */ }
        return u.getAuthority() != null && u.getAuthority().contains("google.android.apps.docs") ? "Google Drive" : name;
    }

    /** What the page can ask for. Called on a background thread. */
    public final class Bridge {
        @JavascriptInterface public String load(String k) { return ok(k) ? Store.read(MainActivity.this, k) : ""; }
        @JavascriptInterface public void save(String k, String v) {
            if (!ok(k)) return;
            Store.write(MainActivity.this, k, v);
            if (k.equals("sits") || k.equals("prefs")) { files.removeCallbacks(backup); files.postDelayed(backup, 1500); }
        }
        private boolean ok(String k) { return k.equals("sits") || k.equals("prefs"); }

        @JavascriptInterface public boolean play(String spec) { stopPreview(); return Player.begin(getApplicationContext(), spec); }
        @JavascriptInterface public String state() { return Player.state(); }
        @JavascriptInterface public void pause() { send(Player.PAUSE); }
        @JavascriptInterface public void resume() { send(Player.RESUME); }
        @JavascriptInterface public void stop() { Player.end(getApplicationContext()); }
        private void send(String a) { if (!Player.state().isEmpty()) Player.ask(MainActivity.this, a); }
        @JavascriptInterface public String done() { return Store.done(MainActivity.this); }
        @JavascriptInterface public void clearDone() { Store.clearDone(MainActivity.this); }

        @JavascriptInterface public void awake(final boolean on) {
            runOnUiThread(new Runnable() { @Override public void run() {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            } });
        }

        /** Plays a bell once, for at most the given seconds (0 = all of it). Unpacking takes a moment, so it is done beside the page. */
        @JavascriptInterface public void preview(final String name, final int ring) {
            final Object mine = new Object();
            wanted = name.isEmpty() ? null : mine;
            if (name.isEmpty()) return;
            new Thread("preview") { @Override public void run() {
                AudioTrack t = null;
                try {
                    short[] b = Score.shorten(Player.bell(MainActivity.this, name), ring), s = new short[b.length + Score.RATE];    // half a second of quiet first
                    System.arraycopy(b, 0, s, Score.RATE, b.length);
                    byte[] bytes = new byte[s.length * 2];
                    Player.pack(s, bytes, s.length);
                    if (wanted != mine) return;      // another bell was tapped, or a sit has started
                    preview = t = Player.open();
                    // Only this thread touches the track, so nobody can close it in the middle of a write
                    for (int at = 0; wanted == mine; Thread.sleep(30)) {
                        int n = at < bytes.length ? t.write(bytes, at, bytes.length - at, AudioTrack.WRITE_NON_BLOCKING) : 0;
                        if (n < 0) throw new IllegalStateException("the output went away, " + n);
                        at += n;
                        if (t.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) t.play();
                        if (at == bytes.length) { until(mine, 2500); break; }     // what is left in the buffer is at most two seconds
                    }
                } catch (Exception e) {
                    Log.e("timer", "preview", e);
                    if (wanted == mine) tell("nativeSay", "That bell did not play.");
                } finally {
                    if (t != null) t.release();
                    if (preview == t) preview = null;
                }
            } }.start();
        }

        /** What the phone allows, as far as an app can see. */
        @JavascriptInterface public String access() throws JSONException {
            return new JSONObject().put("battery", unlimited())
                    .put("background", !getSystemService(ActivityManager.class).isBackgroundRestricted()).toString();
        }
        @JavascriptInterface public void appInfo() { showAppInfo(); }
        @JavascriptInterface public void allowBattery() { askUnlimited(); }
        @JavascriptInterface public String version() { return Updater.installed(MainActivity.this).versionName; }
        /** Android first wants a yes to this app installing anything. That is asked before the download, because Android may close the app over it. */
        @JavascriptInterface public void update() {
            if (getPackageManager().canRequestPackageInstalls()) { Updater.start(getApplicationContext()); return; }
            runOnUiThread(new Runnable() { @Override public void run() {
                try { startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())), SOURCE); }
                catch (RuntimeException e) { tell("nativeSay", "Allow this app to install apps in the phone's settings."); }
            } });
        }
        @JavascriptInterface public String backupState() { return Store.read(MainActivity.this, "backup"); }
        @JavascriptInterface public void exportFile(String name) { pick(Intent.ACTION_CREATE_DOCUMENT, EXPORT, name); }
        @JavascriptInterface public void importFile() { pick(Intent.ACTION_OPEN_DOCUMENT, IMPORT, null); }
        @JavascriptInterface public void chooseBackup() { pick(Intent.ACTION_CREATE_DOCUMENT, CHOOSE, Store.FILE); }
        @JavascriptInterface public void forgetBackup() throws JSONException {
            JSONObject st = Store.obj(Store.read(MainActivity.this, "backup"));
            st.remove("own"); st.remove("ownOk"); st.remove("ownName");
            Store.write(MainActivity.this, "backup", st.toString());
            tell("nativeBackup");
        }
    }
}

package app.bowl.timer;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Fetches the newest version from the releases on GitHub and hands it to Android, which asks before it installs.
 * Goes online only when the button is tapped. Android itself refuses anything that is not signed with this app's key.
 * As a receiver it hears from Android how the installation goes.
 */
public class Updater extends BroadcastReceiver {
    /** Where .github/workflows/build.yml publishes. Not final, so that the test can point it elsewhere. */
    static String releases = "https://github.com/rweilbacher/meditation-timer/releases/";

    interface Screen {
        /** Shows how the update is going. busy: the button has to wait. */
        void update(String text, boolean busy);
        /** Shows Android's question. False if the screen is not in front: it is asked for with question() later. */
        boolean ask(Intent question);
    }
    static volatile Screen screen;
    private static boolean busy;
    private static volatile int current = -1;   // the installation that Android was asked for last
    private static Intent question;

    static PackageInfo installed(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0); }
        catch (PackageManager.NameNotFoundException e) { throw new IllegalStateException(e); }
    }

    /** Android's question, if it came while the screen was not in front. */
    static synchronized Intent question() { Intent q = question; question = null; return q; }

    static void start(final Context c) {
        synchronized (Updater.class) { if (busy) return; busy = true; }
        new Thread("update") { @Override public void run() {
            try { fetch(c); }
            catch (FileNotFoundException e) { Log.e("timer", "update", e); say("No update has been published yet.", false); }
            catch (IOException e) { Log.e("timer", "update", e); say("The update could not be downloaded. Check your connection.", false); }
            catch (JSONException | RuntimeException e) { Log.e("timer", "update", e); say("The update did not work.", false); }
        } }.start();
    }

    private static void say(String text, boolean more) {
        synchronized (Updater.class) { busy = more; }
        Screen s = screen;
        if (s != null) s.update(text, more);
    }

    private static void fetch(Context c) throws IOException, JSONException {
        say("Looking for an update", true);
        current = -1;
        JSONObject newest = new JSONObject(text(releases + "latest/download/update.json"));
        String name = newest.getString("name");
        long size = newest.getLong("size");
        if (newest.getLong("code") <= installed(c).getLongVersionCode()) { say("You have the newest version, " + installed(c).versionName + ".", false); return; }

        PackageInstaller all = c.getPackageManager().getPackageInstaller();
        for (PackageInstaller.SessionInfo old : all.getMySessions()) all.abandonSession(old.getSessionId());   // left over from a download that was cut off
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(c.getPackageName());
        p.setSize(size);
        int id = all.createSession(p);
        boolean handedOver = false;
        try (PackageInstaller.Session s = all.openSession(id)) {
            HttpURLConnection h = open(releases + "download/v" + name + "/timer-" + name + ".apk");
            try (InputStream in = h.getInputStream(); OutputStream out = s.openWrite("timer.apk", 0, size)) {
                byte[] b = new byte[65536];
                long got = 0;
                int shown = -1;
                for (int n; (n = in.read(b)) > 0; ) {
                    out.write(b, 0, n);
                    got += n;
                    int part = (int) (got * 20 / size) * 5;
                    if (part != shown) say("Downloading version " + name + ", " + (shown = part) + "%", true);
                }
                if (got != size) throw new IOException("got " + got + " of " + size + " bytes");
                s.fsync(out);
            } finally { h.disconnect(); }
            // Installing closes the app, and a sit may have been started during the download
            if (!Player.state().isEmpty()) { say("Finish your sit, then tap Update now again.", false); return; }
            say("Installing version " + name + ". The app closes when it is done. Then open it again.", false);   // not busy: if Android's question gets lost, a new tap starts over
            current = id;
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);   // Android fills in the result
            s.commit(PendingIntent.getBroadcast(c, id, new Intent(c, Updater.class), flags).getIntentSender());
            handedOver = true;
        } finally { if (!handedOver) all.abandonSession(id); }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(30000);
        h.setUseCaches(false);
        return h;
    }

    private static String text(String url) throws IOException {
        HttpURLConnection h = open(url);
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            for (int n; (n = in.read(b)) > 0; ) { o.write(b, 0, n); if (o.size() > 100000) throw new IOException("too big"); }
            return new String(o.toByteArray(), StandardCharsets.UTF_8);
        } finally { h.disconnect(); }
    }

    @SuppressWarnings("deprecation")
    @Override public void onReceive(Context c, Intent i) {
        if (i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != current) return;   // an earlier attempt that was given up
        int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent q = i.getParcelableExtra(Intent.EXTRA_INTENT);
            Screen s = screen;
            if (s == null || !s.ask(q)) synchronized (Updater.class) { question = q; }
        } else if (status == PackageInstaller.STATUS_SUCCESS) say("Updated.", false);
        else {
            Log.e("timer", "update refused, " + status + " " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
            say(status == PackageInstaller.STATUS_FAILURE_ABORTED ? "The update was not installed." : status == PackageInstaller.STATUS_FAILURE_STORAGE ? "There is not enough free space for the update."
                    : "Android did not accept the update.", false);
        }
    }
}

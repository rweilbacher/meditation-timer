package app.bowl.timer;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.ApplicationExitInfo;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Plays one sit. A foreground service with a wake lock, so it goes on with the screen locked and the app closed.
 * If the phone stops the app anyway, the sit is brought back from the "active" file: by Android restarting the service,
 * by one of two alarm clocks around the next bell, or by opening the app, whichever comes first.
 */
public class Player extends Service {
    static final String PAUSE = "pause", RESUME = "resume", STOP = "stop", START = "start", WATCH = "watch";
    static final AudioAttributes SOUND = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();

    /** At most this many seconds of the lead-in make up for a slow speaker. */
    static final double HURRY = 2;
    /** The sit in progress, or null. Read by the screen, which may come and go. Guarded by Player.class. */
    private static Sit sit;
    /** Starts asked for but not yet seen by the service. Android closes an app that stops a service before it has shown its notification. */
    private static int asked;
    /** Told when anything changes. */
    static volatile Runnable listener;

    static final class Sit {
        final JSONObject spec;
        volatile double pos;      // seconds into the sit, lead-in included
        volatile boolean started; // sound is coming out
        volatile boolean paused;
        volatile long beat;       // SystemClock.elapsedRealtime() when pos was last right
        int pauses;
        long pausedMs, pausedAt;

        Sit(JSONObject spec) { this.spec = spec; }

        synchronized void setPaused(boolean p) {
            if (p == paused) return;
            long now = System.currentTimeMillis();
            if (p) { pos = at(); started = true; pauses++; pausedAt = now; } else { pausedMs += now - pausedAt; pausedAt = 0; }
            paused = p;
            beat = SystemClock.elapsedRealtime();
            notifyAll();
        }

        /** Sleeps without any work for as long as the sit is paused. */
        synchronized void waitWhilePaused() throws InterruptedException { while (paused) wait(); }

        boolean forCall() { return spec.optBoolean("call"); }
        synchronized void forCall(boolean on) { try { if (on) spec.put("call", true); else spec.remove("call"); } catch (JSONException e) { throw new IllegalStateException(e); } }
        double lead() { return spec.optDouble("wait", 3); }
        double per() { return spec.optInt("T", 1) * 60.0; }
        int rounds() { return spec.optInt("rounds", 0); }
        /** The bell that rang last at this position, counted from 0, or -1. */
        long bellAt(double p) { long k = p < lead() ? -1 : (long) Math.floor((p - lead()) / per()); return rounds() > 0 ? Math.min(rounds(), k) : k; }

        /** Until the sound is out, the countdown runs from the tap. The lead-in is then shortened by the same time. */
        double at() {
            if (started || paused) return pos;
            return Math.max(0, Math.min(HURRY, (System.currentTimeMillis() - spec.optLong("start")) / 1000.0));
        }

        synchronized JSONObject json() {
            try {
                return new JSONObject(spec.toString()).put("pos", Math.round(at() * 1000) / 1000.0).put("isPaused", paused)
                        .put("pauses", pauses).put("pausedMs", pausedMs).put("pausedAt", pausedAt);
            } catch (JSONException e) { throw new IllegalStateException(e); }
        }
    }

    static synchronized String state() { return sit == null ? "" : sit.json().toString(); }

    static boolean begin(Context c, String spec) {
        synchronized (Player.class) {
            if (sit != null) return false;
            try { sit = new Sit(new JSONObject(spec)); } catch (JSONException e) { return false; }
        }
        try {
            ask(c, START);
            return true;
        } catch (RuntimeException e) {
            Log.e("timer", "could not start", e);
            synchronized (Player.class) { sit = null; }
            return false;
        }
    }

    static void ask(Context c, String action) {
        synchronized (Player.class) { asked++; }
        try { c.startForegroundService(new Intent(c, Player.class).setAction(action).putExtra("asked", true)); }
        catch (RuntimeException e) { synchronized (Player.class) { asked--; } throw e; }
    }

    /** Ends the sit and keeps its result in the store, where the screen picks it up now or the next time it opens. */
    static void end(Context c) {
        boolean stop;
        synchronized (Player.class) {
            if (sit == null) return;
            stop = asked == 0;   // otherwise the service stops itself when it gets there
            Store.addDone(c, sit.json());
            sit = null;
        }
        disarm(c);
        changed();
        if (stop) c.stopService(new Intent(c, Player.class));
    }

    // ---- staying alive

    static void save(Context c, Sit s) {
        synchronized (Player.class) {
            if (sit != s) return;
            try { Store.write(c, "active", s.json().put("savedAt", System.currentTimeMillis()).put("boot", boot(c)).toString()); }
            catch (JSONException e) { throw new IllegalStateException(e); }
        }
    }

    private static int boot(Context c) { return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, 0); }

    /** Takes up a sit that the phone cut short, at the moment it would have reached by now. Returns null if there is none, or if too much was missed. */
    static Sit revive(Context c) {
        synchronized (Player.class) {
            if (sit != null) return sit;
            JSONObject o = Store.obj(Store.read(c, "active"));
            if (o.length() == 0) return null;
            Sit s = new Sit(o);
            double gone = (System.currentTimeMillis() - o.optLong("savedAt")) / 1000.0;
            int stops = o.optInt("stops") + 1;
            if (!o.has("savedAt") || o.optInt("boot") != boot(c) || gone < 0 || gone > (o.optBoolean("isPaused") ? 12 * 3600 : s.per() + 120) || stops > 40) return null;
            s.paused = o.optBoolean("isPaused");
            s.pauses = o.optInt("pauses");
            s.pausedMs = o.optLong("pausedMs");
            s.pausedAt = o.optLong("pausedAt");
            s.started = true;
            double was = o.optDouble("pos", 0);
            s.pos = s.paused ? was : was + gone;
            s.beat = SystemClock.elapsedRealtime();
            try {
                o.put("stops", stops).put("why", why(c));
                if (s.bellAt(s.pos) > s.bellAt(was)) o.put("missed", s.bellAt(s.pos)); else o.remove("missed");
            } catch (JSONException e) { throw new IllegalStateException(e); }
            sit = s;
            save(c, s);
            return s;
        }
    }

    /** The app was opened: go on with a sit that was cut short a moment ago, or file it if that was too long ago. */
    static void wakeUp(Context c) {
        synchronized (Player.class) {
            if (sit != null) return;
            if (revive(c) == null) { Store.rescue(c); disarm(c); return; }
        }
        try { ask(c, WATCH); } catch (RuntimeException e) { Log.e("timer", "could not go on", e); }
    }

    /** Android's own note on why the app went away last time. */
    private static String why(Context c) {
        if (Build.VERSION.SDK_INT < 30) return "";
        try {
            List<ApplicationExitInfo> l = c.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null, 0, 1);
            if (l.isEmpty()) return "";
            String d = l.get(0).getDescription();
            return l.get(0).getReason() + (d == null ? "" : " " + d.substring(0, Math.min(100, d.length())));
        } catch (RuntimeException e) { return ""; }
    }

    private static PendingIntent alarm(Context c, int code) {
        return PendingIntent.getForegroundService(c, code, new Intent(c, Player.class).setAction(WATCH), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Two alarm clocks per bell. One shortly before it, in time to bring the app back, and one just after it, to ring late rather than never. */
    static void arm(Context c, Sit s) {
        synchronized (Player.class) {
            if (sit != s || s.paused) return;
            double p = s.at(), next = s.lead() + (s.bellAt(p) + 1) * s.per(), left;
            if (s.rounds() > 0 && s.bellAt(p) >= s.rounds()) left = 15;    // only the last bell is still fading
            else left = next - p;
            long now = System.currentTimeMillis();
            if (left > 30) alarmClock(c, now + (long) ((left - 20) * 1000), alarm(c, 10));
            else c.getSystemService(AlarmManager.class).cancel(alarm(c, 10));
            alarmClock(c, now + (long) ((left + 2) * 1000), alarm(c, 11));
        }
    }

    private static void alarmClock(Context c, long at, PendingIntent p) {
        AlarmManager m = c.getSystemService(AlarmManager.class);
        try {
            m.setAlarmClock(new AlarmManager.AlarmClockInfo(at, PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE)), p);
        } catch (SecurityException e) {     // exact alarms switched off: the next best
            m.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
        }
    }

    private static void disarm(Context c) {
        AlarmManager m = c.getSystemService(AlarmManager.class);
        m.cancel(alarm(c, 10));
        m.cancel(alarm(c, 11));
    }

    static void changed() { Runnable r = listener; if (r != null) r.run(); }

    /** The file of a bell. An update may take a bell away in the middle of a sit or before an old one is brought back, and no sit should go silent for that. */
    private static InputStream asset(Context c, String name) throws IOException {
        for (String n : new String[]{name, name.replaceAll("-(p|c|stereo)$", ""), "om"}) {
            try { return c.getAssets().open("bells/" + n + ".flac"); } catch (IOException e) { /* the next one */ }
        }
        throw new IOException("no bell");
    }

    /** A bell as left and right in turn. */
    static short[] bell(Context c, String name) throws IOException {
        if (!name.matches("[a-z-]+")) throw new IOException("bad name");
        try (InputStream in = asset(c, name)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
            return Flac.stereo(o.toByteArray());
        }
    }

    // ---- one instance per sit

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean quit;
    private volatile AudioTrack track;
    private Thread thread;
    private final Map<String, short[]> bells = new HashMap<>();    // unpacked once per sit. Only the sound thread uses it
    private MediaSession session;
    private PowerManager.WakeLock wake;
    private AudioManager audio;
    private boolean inCall;     // a call was on when last looked, so a sit started or resumed during one is left alone

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        audio = getSystemService(AudioManager.class);
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bowl:sit");
        wake.setReferenceCounted(false);
        NotificationChannel ch = new NotificationChannel("sit", "Sit in progress", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        session = new MediaSession(this, "sit");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { setPaused(false); }
            @Override public void onPause() { setPaused(true); }
            @Override public void onStop() { end(Player.this); }
            @Override public void onCustomAction(String a, Bundle b) { if (STOP.equals(a)) end(Player.this); }
        });
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String a = i == null || i.getAction() == null ? "" : i.getAction();
        if (i != null && i.getBooleanExtra("asked", false)) synchronized (Player.class) { asked--; }
        Sit s = START.equals(a) || STOP.equals(a) && current() != null ? current() : revive(this);
        try { show(s); }   // must follow every startForegroundService, even if the sit is already over
        catch (RuntimeException e) {     // Android may refuse when it restarts the service itself. The alarm clocks are allowed to.
            Log.e("timer", "not allowed to come back yet", e);
            if (s != null) { arm(this, s); synchronized (Player.class) { sit = null; } }
            stopSelf(id);
            return START_NOT_STICKY;
        }
        if (s == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(id); return START_NOT_STICKY; }
        if (thread == null || !thread.isAlive() && !quit) play(s);
        if (PAUSE.equals(a)) setPaused(true);
        else if (RESUME.equals(a)) setPaused(false);
        else if (STOP.equals(a)) end(this);
        return START_STICKY;
    }

    private static Sit current() { synchronized (Player.class) { return sit; } }

    private void play(final Sit s) {
        session.setActive(true);
        inCall = !s.forCall() && audio.getMode() != AudioManager.MODE_NORMAL;
        if (!s.paused || s.forCall()) { wake.acquire(); watchCalls(); }
        arm(this, s);
        save(this, s);
        thread = new Thread("sit") {
            @Override public void run() {
                // A sit never ends because of a sound problem. Take a new audio track and go on where the clock is.
                while (!quit) {
                    try { s.waitWhilePaused(); if (sound(s)) break; else continue; }
                    catch (InterruptedException e) { break; }
                    catch (Exception e) { Log.e("timer", "sound stopped, trying again", e); }
                    try { Thread.sleep(700); } catch (InterruptedException e) { break; }
                }
                if (!quit) main.post(new Runnable() { @Override public void run() { if (current() == s) end(Player.this); } });
            }
        };
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    static void pack(short[] from, byte[] to, int n) {
        for (int i = 0; i < n; i++) { to[2 * i] = (byte) from[i]; to[2 * i + 1] = (byte) (from[i] >> 8); }
    }

    static AudioTrack open() {
        AudioTrack t = new AudioTrack.Builder().setAudioAttributes(SOUND)
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(Score.RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(Score.RATE * 2 * 4).build();
        if (t.getState() != AudioTrack.STATE_INITIALIZED) { t.release(); throw new IllegalStateException("no audio track"); }
        return t;
    }

    private short[] unpacked(String name, int ring) throws IOException {
        short[] s = bells.get(name);
        if (s == null) bells.put(name, s = Score.shorten(bell(this, name), ring));
        return s;
    }

    /** Runs until the sit ends (true) or is paused (false), and holds no audio track in between. The position comes from what the speaker has played, so the bells and the clock cannot drift apart. */
    private boolean sound(Sit s) throws Exception {
        String b = s.spec.getString("bell"), next = s.spec.optString("next", b);
        int ring = s.spec.optInt("ring");
        short[] one = unpacked(b, ring), two = unpacked(next, ring);
        if (quit) return true;     // the sit ended meanwhile
        Score score = new Score(s.spec.optDouble("wait", 3), s.spec.getInt("T"), s.spec.optInt("rounds", 0), one, two);
        int chunk = Score.RATE / 5;      // everything here counts in frames: two samples, four bytes
        short[] buf = new short[chunk * 2];
        byte[] bytes = new byte[buf.length * 2];
        long from = 0;
        if (s.started) {      // going on after a stop: catch up with the clock
            long had = s.bellAt(s.pos);
            if (!s.paused) s.pos += (SystemClock.elapsedRealtime() - s.beat) / 1000.0;
            if (s.bellAt(s.pos) > had) s.spec.put("missed", s.bellAt(s.pos));
            s.beat = SystemClock.elapsedRealtime();
            from = Math.round(s.pos * Score.RATE);
            long k = s.spec.optLong("missed", -1);
            if (k >= 0 && s.bellAt(s.pos) == k && s.pos - s.lead() - k * s.per() < Math.min(120, s.per() - 1 - Math.max(one.length, two.length) / 2.0 / Score.RATE)) score.ringLate(k, from + Score.RATE / 2);
            s.spec.remove("missed");
        }
        long base = from, written = from, saved = System.currentTimeMillis(), skipped = 0, head = -1, bells = s.bellAt(s.pos);   // base: frames played on earlier tracks; skipped: lead-in left out
        int have = 0, off = 0;
        AudioTrack t = open();
        track = t;
        // A small buffer starts sooner and leaves room to shorten the lead-in. It grows once the sound is out.
        int first = s.started ? 0 : Math.max(Score.RATE / 2, t.setBufferSizeInFrames(Score.RATE / 2));
        long begun = System.currentTimeMillis(), still = SystemClock.elapsedRealtime();
        try {
            while (!quit) {
                if (s.paused) return false;
                if (s.started || written < first || System.currentTimeMillis() - begun > 1000) {   // hold back until the sound is out, but never for long
                    if (off == have) {
                        have = score.end() < 0 ? chunk : (int) Math.min(chunk, score.end() + Score.RATE / 2 - written);
                        off = 0;
                        if (have > 0) { score.fill(written, buf, have); pack(buf, bytes, have * 2); } else have = 0;
                    }
                    int n = off < have ? t.write(bytes, off * 4, (have - off) * 4, AudioTrack.WRITE_NON_BLOCKING) : 0;
                    if (n < 0) throw new IOException("the output went away, " + n);
                    n /= 4;               // bytes to frames
                    off += n; written += n;
                    if (t.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) t.play();
                    if (n > 0 && off == have) continue;   // room for more
                }
                long heard = base + (t.getPlaybackHeadPosition() & 0xffffffffL);
                if (!s.started && heard > 0) {
                    double late = s.pauses > 0 ? 0 : s.at() - heard / (double) Score.RATE;
                    skipped = Math.max(0, Math.min(Math.round(late * Score.RATE), score.lead() - written - Score.RATE / 5));
                    score.hurry(skipped);
                    s.started = true;
                    t.setBufferSizeInFrames(t.getBufferCapacityInFrames());
                }
                long up = SystemClock.elapsedRealtime();
                if (heard != head) {
                    head = heard;
                    synchronized (s) { if (s.started && !s.paused) { s.pos = (heard + skipped) / (double) Score.RATE; s.beat = up; } }
                    still = up;
                }
                else if (up - still > 5000) throw new IOException("the output stands still");
                if (score.end() >= 0 && heard >= score.end()) return true;
                long now = System.currentTimeMillis();
                if (s.bellAt(s.pos) != bells) { bells = s.bellAt(s.pos); saved = 0; arm(this, s); }
                if (now - saved > 10000) { saved = now; save(this, s); }
                Thread.sleep(s.started ? 50 : 10);
            }
            return true;
        } finally {
            track = null;
            t.release();
        }
    }

    private void setPaused(boolean p) { setPaused(p, false); }

    /** A pause for a call ends with the call, so the phone is kept awake to notice that. Any other pause sleeps. */
    private void setPaused(boolean p, boolean forCall) {
        Sit s = current();
        if (s == null || s.paused == p) return;
        s.forCall(forCall);
        if (!p) { wake.acquire(); inCall = audio.getMode() != AudioManager.MODE_NORMAL; watchCalls(); }
        s.setPaused(p);
        AudioTrack t = track;
        if (p) {
            try { if (t != null) t.pause(); } catch (IllegalStateException e) { /* already closed */ }
            if (!forCall) { wake.release(); main.removeCallbacks(callWatch); }
            disarm(this);
        } else arm(this, s);
        save(this, s);
        show(s);
        changed();
    }

    // Timer never asks for the sound to itself (audio focus), because that would stop music or a guided meditation.
    // The price is that Android doesn't say when a call comes, so it looks once a second. That needs no permission.
    private final Runnable callWatch = new Runnable() {
        @Override public void run() {
            Sit s = current();
            if (s == null || quit) return;
            int m = audio.getMode();
            boolean call = m == AudioManager.MODE_RINGTONE || m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION;
            if (call && !inCall && !s.paused) { inCall = true; setPaused(true, true); }
            else if (!call && s.paused && s.forCall()) setPaused(false, false);
            inCall = call;
            if (!s.paused || s.forCall()) main.postDelayed(this, 1000);
        }
    };

    private void watchCalls() { main.removeCallbacks(callWatch); main.postDelayed(callWatch, 1000); }

    private PendingIntent ask(String action, int code) {
        return PendingIntent.getService(this, code, new Intent(this, Player.class).setAction(action), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void show(Sit s) {
        boolean paused = s != null && s.paused;
        String title = s == null ? "Timer" : s.spec.optString("title", "Timer");
        session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, paused ? "Paused" : "Sitting").build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP)
                .addCustomAction(new PlaybackState.CustomAction.Builder(STOP, "Finish", R.drawable.stop).build())
                .setState(paused ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, paused ? 0 : 1).build());
        Notification n = new Notification.Builder(this, "sit").setSmallIcon(R.drawable.note).setContentTitle(title)
                .setContentText(paused ? "Paused" : "Sitting").setOngoing(true).setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, paused ? R.drawable.play : R.drawable.pause),
                        paused ? "Resume" : "Pause", ask(paused ? RESUME : PAUSE, 1)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.stop), "Finish", ask(STOP, 2)).build())
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1)).build();
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
    }

    @Override public void onDestroy() {
        quit = true;
        if (thread != null) thread.interrupt();
        main.removeCallbacks(callWatch);
        session.setActive(false);
        session.release();
        if (wake.isHeld()) wake.release();
        super.onDestroy();
    }
}

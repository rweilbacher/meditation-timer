package app.bowl.timer;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.AtomicFile;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Small files in the app's private folder, plus the backup copies outside it. */
final class Store {
    static final String FOLDER = "Meditation timer", FILE = "meditation-timer-backup.json";

    static synchronized String read(Context c, String key) {
        try { return new String(new AtomicFile(new File(c.getFilesDir(), key + ".json")).readFully(), StandardCharsets.UTF_8); }
        catch (FileNotFoundException e) { return ""; }
        catch (IOException e) { Log.e("timer", "read " + key, e); return ""; }
    }

    static synchronized boolean write(Context c, String key, String value) {
        AtomicFile f = new AtomicFile(new File(c.getFilesDir(), key + ".json"));
        FileOutputStream o = null;
        try { o = f.startWrite(); o.write(value.getBytes(StandardCharsets.UTF_8)); f.finishWrite(o); return true; }
        catch (IOException e) { Log.e("timer", "write " + key, e); if (o != null) f.failWrite(o); return false; }
    }

    static synchronized void addDone(Context c, JSONObject sit) {
        JSONArray a;
        try { a = new JSONArray(read(c, "done")); } catch (JSONException e) { a = new JSONArray(); }
        a.put(sit);
        if (write(c, "done", a.toString())) write(c, "active", "");
    }

    /** Sits that ended since the screen last asked. They stay in the file until clearDone, so a crash in between loses nothing. */
    static synchronized String done(Context c) { return read(c, "done"); }
    static synchronized void clearDone(Context c) { write(c, "done", ""); }

    /** Files a sit that was running when the phone or the app was shut down and that can't go on. Only while no sit is running. */
    static synchronized void rescue(Context c) {
        String s = read(c, "active");
        if (s.isEmpty()) return;
        try { addDone(c, new JSONObject(s).put("cut", true)); } catch (JSONException e) { write(c, "active", ""); }
    }

    static JSONObject obj(String s) { try { return new JSONObject(s); } catch (JSONException e) { return new JSONObject(); } }

    static String bundle(Context c) throws JSONException {
        return new JSONObject().put("app", "meditation-timer").put("version", 1).put("saved", new java.util.Date().getTime())
                .put("prefs", obj(read(c, "prefs"))).put("sits", obj(read(c, "sits"))).toString(1);
    }

    static void put(ContentResolver r, Uri u, String text) throws IOException {
        try (OutputStream o = r.openOutputStream(u, "wt")) {
            if (o == null) throw new IOException("no stream");
            o.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    static String get(ContentResolver r, Uri u) throws IOException {
        try (InputStream in = r.openInputStream(u)) {
            if (in == null) throw new IOException("no stream");
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) { o.write(b, 0, n); if (o.size() > 30 << 20) throw new IOException("too big"); }
            return new String(o.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** Copies everything to Documents, which survives removing the app, and to the place the person picked, if any. */
    static synchronized void backup(Context c) {
        if (obj(read(c, "sits")).length() == 0) return;   // never replace a backup with nothing
        JSONObject st = obj(read(c, "backup"));
        ContentResolver r = c.getContentResolver();
        try {
            String sum = Integer.toHexString((read(c, "prefs") + read(c, "sits") + st.optString("own")).hashCode());
            if (sum.equals(st.optString("sum")) && st.optBoolean("docsOk") && st.optBoolean("ownOk", true)) return;   // nothing new to copy
            String text = bundle(c);
            st.put("docsOk", false);
            try {
                String at = st.optString("docs");
                boolean ok = false;
                if (!at.isEmpty()) try { put(r, Uri.parse(at), text); ok = true; } catch (IOException | RuntimeException e) { /* deleted: make a new one */ }
                if (!ok) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, FILE);
                    v.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
                    v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS + "/" + FOLDER);
                    Uri u = r.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
                    if (u == null) throw new IOException("no place in Documents");
                    put(r, u, text);
                    st.put("docs", u.toString());
                }
                st.put("docsOk", true);
            } catch (IOException | RuntimeException e) { Log.e("timer", "backup to Documents", e); }
            String own = st.optString("own");
            if (!own.isEmpty()) {
                try { put(r, Uri.parse(own), text); st.put("ownOk", true); }
                catch (IOException | RuntimeException e) { Log.e("timer", "backup to chosen place", e); st.put("ownOk", false); }
            }
            st.put("sum", sum).put("at", System.currentTimeMillis());
            write(c, "backup", st.toString());
        } catch (JSONException e) { Log.e("timer", "backup", e); }
    }
}

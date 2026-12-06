package app.firetv.home;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * "Continúa viendo" con el título real: Android solo deja leer las sesiones de video/música
 * (lo que muestran Netflix, YouTube, Disney+… a Alexa) a un servicio de notificaciones.
 * No lee ni guarda notificaciones: solo título, subtítulo, portada y minuto de lo que se reproduce.
 * Se activa por ADB: cmd notification allow_listener app.firetv.home/app.firetv.home.MediaListener
 */
public class MediaListener extends NotificationListenerService {
    private MediaSessionManager msm;
    private final Map<MediaSession.Token, MediaController.Callback> watching = new HashMap<>();
    private final MediaSessionManager.OnActiveSessionsChangedListener onChange = new MediaSessionManager.OnActiveSessionsChangedListener() {
        public void onActiveSessionsChanged(List<MediaController> list) { follow(list); }
    };

    @Override
    public void onListenerConnected() {
        try {
            msm = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            ComponentName me = new ComponentName(this, MediaListener.class);
            msm.addOnActiveSessionsChangedListener(onChange, me, new Handler(Looper.getMainLooper()));
            follow(msm.getActiveSessions(me));
        } catch (Exception ignored) { }
    }

    @Override
    public void onListenerDisconnected() {
        try { if (msm != null) msm.removeOnActiveSessionsChangedListener(onChange); } catch (Exception ignored) { }
        watching.clear();
    }

    private void follow(List<MediaController> list) {
        if (list == null) return;
        Map<MediaSession.Token, MediaController.Callback> keep = new HashMap<>();
        for (final MediaController mc : list) {
            MediaSession.Token k = mc.getSessionToken();
            MediaController.Callback cb = watching.remove(k);
            if (cb == null) {
                cb = new MediaController.Callback() {
                    @Override public void onMetadataChanged(MediaMetadata m) { save(MediaListener.this, mc); }
                    @Override public void onPlaybackStateChanged(PlaybackState s) { save(MediaListener.this, mc); }
                };
                mc.registerCallback(cb, new Handler(Looper.getMainLooper()));
            }
            keep.put(k, cb);
            save(this, mc);
        }
        watching.clear();
        watching.putAll(keep); // las sesiones que se cerraron ya no avisan; lo último guardado se queda
    }

    /* ------------------------------ guardado ------------------------------ */

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("media", Context.MODE_PRIVATE); }

    static boolean enabled(Context c) {
        String s = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(c.getPackageName() + "/");
    }

    /** Guarda lo que se está viendo en una app (solo si tiene título). */
    static void save(Context c, MediaController mc) {
        try {
            MediaMetadata m = mc.getMetadata();
            if (m == null) return;
            String title = first(m, MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE);
            if (title == null || title.trim().isEmpty()) return;
            String sub = first(m, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM);
            String pkg = mc.getPackageName();
            PlaybackState ps = mc.getPlaybackState();
            JSONObject o = new JSONObject();
            o.put("pkg", pkg).put("title", title.trim()).put("sub", sub == null ? "" : sub.trim());
            o.put("dur", m.getLong(MediaMetadata.METADATA_KEY_DURATION));
            if (ps != null) {
                o.put("pos", ps.getPosition()).put("state", ps.getState()).put("speed", ps.getPlaybackSpeed());
                // el minuto se mide contra el reloj de arranque; lo pasamos a hora real
                o.put("posAt", System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtime() - ps.getLastPositionUpdateTime()));
            }
            o.put("at", System.currentTimeMillis());
            SharedPreferences p = prefs(c);
            JSONObject old = null;
            try { old = new JSONObject(p.getString(pkg, "")); } catch (Exception ignored) { }
            boolean sameTitle = old != null && title.trim().equals(old.optString("title"));
            if (!sameTitle || !new File(c.getFilesDir(), "art-" + pkg + ".jpg").exists()) saveArt(c, pkg, m);
            p.edit().putString(pkg, o.toString()).apply();
        } catch (Exception ignored) { }
    }

    private static String first(MediaMetadata m, String... keys) {
        for (String k : keys) {
            CharSequence v = m.getText(k);
            if (v != null && v.length() > 0) return v.toString();
        }
        return null;
    }

    private static void saveArt(Context c, String pkg, MediaMetadata m) {
        File f = new File(c.getFilesDir(), "art-" + pkg + ".jpg");
        Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        if (b == null) { f.delete(); return; }
        try {
            int w = Math.min(480, b.getWidth()), h = Math.max(1, b.getHeight() * w / b.getWidth());
            Bitmap s = Bitmap.createScaledBitmap(b, w, h, true);
            FileOutputStream out = new FileOutputStream(f);
            s.compress(Bitmap.CompressFormat.JPEG, 82, out);
            out.close();
        } catch (Exception e) { f.delete(); }
    }

    /** Para el diseño: lo último que se vio en esa app, con la portada como data URL. */
    static String json(Context c, String pkg) {
        try {
            // si la sesión sigue abierta, refrescamos el minuto primero
            if (enabled(c)) {
                MediaSessionManager msm = (MediaSessionManager) c.getSystemService(Context.MEDIA_SESSION_SERVICE);
                for (MediaController mc : msm.getActiveSessions(new ComponentName(c, MediaListener.class)))
                    if (mc.getPackageName().equals(pkg)) save(c, mc);
            }
            String s = prefs(c).getString(pkg, null);
            if (s == null) return "";
            JSONObject o = new JSONObject(s);
            File f = new File(c.getFilesDir(), "art-" + pkg + ".jpg");
            if (f.exists()) {
                byte[] buf = new byte[(int) f.length()];
                FileInputStream in = new FileInputStream(f);
                int n = 0;
                while (n < buf.length) { int r = in.read(buf, n, buf.length - n); if (r < 0) break; n += r; }
                in.close();
                o.put("art", "data:image/jpeg;base64," + Base64.encodeToString(buf, Base64.NO_WRAP));
            }
            return o.toString();
        } catch (Exception e) {
            return "";
        }
    }
}

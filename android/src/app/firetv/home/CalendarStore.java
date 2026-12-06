package app.firetv.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Guarda la cuenta de calendario (cifrada con una llave del sistema que no sale de la tele),
 * sincroniza cada 15 minutos y entrega los eventos al diseño como JSON.
 */
final class CalendarStore {
    private static final String KEY_ALIAS = "inicio-calendario";
    private static final long EVERY_MS = 15 * 60 * 1000L;
    private static final int DAYS = 8;

    private final SharedPreferences prefs;
    private volatile boolean syncing;
    private CalSetupServer setup;

    CalendarStore(Context c) {
        prefs = c.getSharedPreferences("calendario", Context.MODE_PRIVATE);
    }

    boolean connected() { return prefs.contains("cred"); }

    /* ------------------------------ conectar desde el teléfono ------------------------------ */

    synchronized String startSetup() {
        stopSetup();
        setup = new CalSetupServer(CalDav.ICLOUD, new CalSetupServer.Listener() {
            public void saved(String user, String pass, List<CalDav.Cal> chosen) { save(user, pass, chosen); }
        });
        JSONObject o = new JSONObject();
        try {
            String url = setup.start();
            if (url == null) o.put("error", "La tele no está conectada a tu red.");
            else { o.put("url", url); o.put("code", setup.code()); }
        } catch (Exception e) {
            try { o.put("error", "No pude abrir la página de conexión."); } catch (Exception ignored) { }
        }
        return o.toString();
    }

    synchronized String setupStatus() {
        JSONObject o = new JSONObject();
        try {
            o.put("state", setup == null ? CalSetupServer.CLOSED : setup.state());
            o.put("error", setup == null ? "" : setup.error());
        } catch (Exception ignored) { }
        return o.toString();
    }

    synchronized void stopSetup() {
        if (setup != null) setup.stop();
        setup = null;
    }

    private void save(String user, String pass, List<CalDav.Cal> chosen) {
        try {
            JSONObject cred = new JSONObject().put("user", user).put("pass", pass);
            JSONArray cals = new JSONArray();
            for (CalDav.Cal c : chosen) cals.put(new JSONObject().put("href", c.href).put("name", c.name).put("color", c.color));
            prefs.edit().putString("cred", encrypt(cred.toString())).putString("cals", cals.toString())
                    .putString("user", user).remove("events").remove("error").putLong("updated", 0).apply();
            syncNow();
        } catch (Exception e) {
            prefs.edit().putString("error", "No pude guardar la cuenta en la tele.").apply();
        }
    }

    void disconnect() {
        prefs.edit().clear().apply();
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            ks.deleteEntry(KEY_ALIAS);
        } catch (Exception ignored) { }
    }

    /* ------------------------------ sincronizar ------------------------------ */

    /** Sincroniza si pasaron 15 min (se llama al volver al inicio y con un temporizador). */
    void syncIfStale() {
        if (connected() && System.currentTimeMillis() - prefs.getLong("updated", 0) > EVERY_MS) syncNow();
    }

    void syncNow() {
        if (syncing || !connected()) return;
        syncing = true;
        new Thread(new Runnable() {
            public void run() {
                try { sync(); } finally { syncing = false; }
            }
        }, "cal-sync").start();
    }

    private void sync() {
        try {
            JSONObject cred = new JSONObject(decrypt(prefs.getString("cred", "")));
            JSONArray a = new JSONArray(prefs.getString("cals", "[]"));
            List<CalDav.Cal> cals = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject c = a.getJSONObject(i);
                cals.add(new CalDav.Cal(c.getString("href"), c.optString("name"), c.optString("color")));
            }
            Calendar day = Calendar.getInstance();
            day.set(Calendar.HOUR_OF_DAY, 0); day.set(Calendar.MINUTE, 0); day.set(Calendar.SECOND, 0); day.set(Calendar.MILLISECOND, 0);
            long from = day.getTimeInMillis(), to = from + DAYS * 86400000L;
            List<CalDav.Event> evs = new CalDav(CalDav.ICLOUD, cred.getString("user"), cred.getString("pass")).events(cals, from, to);
            JSONArray out = new JSONArray();
            for (CalDav.Event e : evs) {
                out.put(new JSONObject().put("title", e.title == null ? "(Sin título)" : e.title).put("start", e.start).put("end", e.end)
                        .put("allDay", e.allDay).put("location", e.location == null ? "" : e.location)
                        .put("cal", e.calName).put("color", e.color));
            }
            prefs.edit().putString("events", out.toString()).putLong("updated", System.currentTimeMillis()).remove("error").apply();
        } catch (CalDav.CalError e) {
            prefs.edit().putString("error", e.getMessage()).putLong("updated", System.currentTimeMillis()).apply();
        } catch (Exception e) {
            prefs.edit().putString("error", "Sin conexión con iCloud").apply(); // se reintenta en el siguiente ciclo
        }
    }

    /** Lo que ve el diseño: {connected, user, calendars:[{name,color}], events:[...], updated, error}. */
    String json() {
        JSONObject o = new JSONObject();
        try {
            o.put("connected", connected());
            o.put("user", prefs.getString("user", ""));
            JSONArray cals = new JSONArray();
            JSONArray a = new JSONArray(prefs.getString("cals", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject c = a.getJSONObject(i);
                cals.put(new JSONObject().put("name", c.optString("name")).put("color", c.optString("color")));
            }
            o.put("calendars", cals);
            o.put("events", new JSONArray(prefs.getString("events", "[]")));
            o.put("updated", prefs.getLong("updated", 0));
            o.put("syncing", syncing);
            o.put("error", prefs.getString("error", ""));
        } catch (Exception ignored) { }
        return o.toString();
    }

    /* ------------------------------ cifrado ------------------------------ */

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(KEY_ALIAS, null)).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }

    private static String encrypt(String plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = c.getIV(), data = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(data, Base64.NO_WRAP);
    }

    private static String decrypt(String stored) throws Exception {
        String[] p = stored.split(":");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(p[0], Base64.NO_WRAP)));
        return new String(c.doFinal(Base64.decode(p[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }
}

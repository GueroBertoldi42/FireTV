package app.firetv.home;

import android.app.Activity;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Inicio para Fire TV: una WebView a pantalla completa que carga el diseño desde
 * GitHub Pages (se actualiza solo) y, sin internet, la copia incluida en la app.
 * El objeto JavaScript "TV" da acceso a las apps instaladas, abrirlas y la última usada.
 */
public class MainActivity extends Activity {
    static final String REMOTE_URL = "@REMOTE_URL@";
    static final String LOCAL_URL = "file:///android_asset/web/index.html";
    static final long RELOAD_AFTER_MS = 60 * 60 * 1000L;

    private WebView web;
    private SharedPreferences prefs;
    private long loadedAt;
    private boolean usingLocal;
    private final Map<String, String> imageCache = new HashMap<>();
    private CalendarStore cal;
    private final android.os.Handler timer = new android.os.Handler();
    /** Inicios (volver a ellos no es "volver a lo que veías"). */
    static final Set<String> HOMES = new HashSet<>(Arrays.asList("com.amazon.tv.launcher", "io.github.toolicious.homeonfire", "com.leanbitlab.ltvL"));
    /** Pantallas de paso: salvapantallas, ambiente, Alexa, perfiles, ajustes. */
    static final Set<String> PASSING = new HashSet<>(Arrays.asList("com.amazon.ftv.screensaver", "com.amazon.tv.ftvambient", "com.amazon.vizzini", "com.android.packageinstaller",
            "com.android.systemui", "com.amazon.ftv.profilepicker", "android", "com.amazon.tv.settings.v2", "com.android.settings"));
    private long wakeSignal;
    private final BroadcastReceiver wakeRx = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) { wakeSignal = System.currentTimeMillis(); }
    };
    private final Runnable calTick = new Runnable() {
        public void run() { cal.syncIfStale(); timer.postDelayed(this, 5 * 60 * 1000L); }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        prefs = getSharedPreferences("inicio", MODE_PRIVATE);
        cal = new CalendarStore(this);
        readExtras(getIntent());
        IntentFilter wf = new IntentFilter(Intent.ACTION_SCREEN_ON);
        wf.addAction(Intent.ACTION_DREAMING_STOPPED);
        registerReceiver(wakeRx, wf);

        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        web.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setAllowFileAccess(true);
        web.setInitialScale(0);
        web.addJavascriptInterface(new Bridge(), "TV");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError err) {
                if (req.isForMainFrame() && !usingLocal) loadLocal();
            }
            @Override
            public void onReceivedHttpError(WebView v, WebResourceRequest req, WebResourceResponse res) {
                if (req.isForMainFrame() && !usingLocal && res.getStatusCode() >= 400) loadLocal();
            }
        });
        setContentView(web);
        loadRemote();
    }

    private void loadRemote() {
        usingLocal = false;
        loadedAt = SystemClock.elapsedRealtime();
        // ?v= evita que la WebView reuse una copia vieja del diseño tras subir cambios (las fotos sí se guardan)
        web.loadUrl(REMOTE_URL + "?v=" + (System.currentTimeMillis() / 60000));
    }

    private void loadLocal() {
        usingLocal = true;
        loadedAt = SystemClock.elapsedRealtime();
        web.loadUrl(LOCAL_URL);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        readExtras(intent);
        if (intent.getBooleanExtra("reload", false)) loadRemote();
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(wakeRx); } catch (Exception ignored) { }
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        returnAfterWake();
        web.requestFocus();
        timer.removeCallbacks(calTick);
        timer.post(calTick);
        web.evaluateJavascript("window.onTVResume&&window.onTVResume()", null);
    }

    @Override
    protected void onStop() {
        super.onStop();
        timer.removeCallbacks(calTick);
        cal.stopSetup(); // la página del teléfono solo vive mientras ves la ventana de conectar
        // El diseño nuevo se baja mientras estás en otra app, no al volver: así Home muestra Inicio al instante.
        if (SystemClock.elapsedRealtime() - loadedAt > RELOAD_AFTER_MS || usingLocal) loadRemote();
    }

    /**
     * Al despertar la tele (o al quitarse el salvapantallas) Fire OS manda "Inicio" por su cuenta
     * (com.amazon.venezia). Si eso pasó hace segundos, regresamos a la app que estaba en pantalla
     * antes de dormir, que retoma donde se quedó. Se desactiva en ☰ → "Al despertar".
     */
    private boolean returnAfterWake() {
        if ("false".equals(prefs.getString("js.wakeReturn", null))) return false;
        long now = System.currentTimeMillis(), wake = wakeSignal;
        try {
            UsageStatsManager um = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            UsageEvents ev = um.queryEvents(now - 12 * 3600000L, now);
            UsageEvents.Event e = new UsageEvents.Event();
            List<String> pk = new ArrayList<>();
            List<Long> ts = new ArrayList<>();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                int t = e.getEventType();
                if (t == 15) wake = Math.max(wake, e.getTimeStamp());          // SCREEN_INTERACTIVE
                else if (t == 1) { pk.add(e.getPackageName()); ts.add(e.getTimeStamp()); } // ACTIVITY_RESUMED
            }
            if (wake == 0 || now - wake > 6000 || wake <= prefs.getLong("wakeHandled", 0)) return false;
            prefs.edit().putLong("wakeHandled", wake).apply(); // una sola vez por despertar: si luego eliges Inicio, te quedas
            for (int i = pk.size() - 1; i >= 0; i--) {
                if (ts.get(i) >= wake - 500) continue; // lo que se abrió al despertar (el inicio de Amazon, este)
                String p = pk.get(i);
                if (PASSING.contains(p)) continue;
                if (p.equals(getPackageName()) || HOMES.contains(p)) return false; // estabas en el inicio: nada que hacer
                PackageManager pm = getPackageManager();
                Intent li = pm.getLeanbackLaunchIntentForPackage(p);
                if (li == null) li = pm.getLaunchIntentForPackage(p);
                if (li == null) return false;
                startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); // trae su tarea al frente, tal como estaba
                return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    @Override
    public void onBackPressed() {
        // Es la pantalla de inicio: Atrás no la cierra, se lo pasamos al diseño.
        web.evaluateJavascript("window.onTVBack&&window.onTVBack()", null);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if ((k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 1) {
            web.evaluateJavascript("window.onTVHold&&window.onTVHold()", null); // mantener OK = mover app
        }
        if (k == KeyEvent.KEYCODE_MENU && e.getAction() == KeyEvent.ACTION_UP) {
            web.evaluateJavascript("window.onTVMenu&&window.onTVMenu()", null);
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    /** Ajustes por ADB: am start -n app.firetv.home/.MainActivity --es city "Ciudad" --es lat 19.4 --es lon -99.1 */
    private void readExtras(Intent i) {
        if (i == null) return;
        SharedPreferences.Editor ed = prefs.edit();
        for (String k : new String[]{"city", "lat", "lon"}) {
            String v = i.getStringExtra(k);
            if (v != null) ed.putString(k, v);
        }
        ed.apply();
    }

    private Bitmap render(Drawable d, int w, int h) {
        if (d instanceof BitmapDrawable && ((BitmapDrawable) d).getBitmap() != null) {
            return Bitmap.createScaledBitmap(((BitmapDrawable) d).getBitmap(), w, h, true);
        }
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        d.setBounds(0, 0, w, h);
        d.draw(c);
        return b;
    }

    private String dataUrl(Bitmap b) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, out);
        return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }

    private String encode(Drawable d, int w, int h) { return dataUrl(render(d, w, h)); }

    /** Icono en la mejor resolución disponible (el de 160 dpi se ve borroso en la tele). */
    private Drawable bigIcon(PackageManager pm, ResolveInfo ri, ApplicationInfo ai) {
        try {
            int res = ri.activityInfo.getIconResource();
            if (res == 0) res = ai.icon;
            if (res != 0) {
                Drawable d = pm.getResourcesForApplication(ai).getDrawableForDensity(res, android.util.DisplayMetrics.DENSITY_XXXHIGH, null);
                if (d != null) return d;
            }
        } catch (Exception ignored) { }
        return ri.loadIcon(pm);
    }

    /** Icono que llena todo el cuadro (como Xbox): devuelve su color de fondo, si no, null. */
    private String fullBleedColor(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight(), m = w / 10;
        int[][] pts = {{m, m}, {w - m, m}, {m, h - m}, {w - m, h - m}, {2, h / 2}, {w - 3, h / 2}};
        for (int[] p : pts) if (Color.alpha(b.getPixel(p[0], p[1])) < 250) return null;
        int c = b.getPixel(2, h / 2);
        return String.format("#%06X", c & 0xFFFFFF);
    }

    /** Banner sin logo (un solo color): mejor mostrar el icono con el nombre. */
    private boolean isFlat(Drawable d) {
        final int W = 64, H = 36;
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        d.setBounds(0, 0, W, H);
        d.draw(c);
        int[] px = new int[W * H];
        b.getPixels(px, 0, W, 0, 0, W, H);
        int edges = 0;
        for (int y = 2; y < H - 2; y++) for (int x = 2; x < W - 3; x++) {
            int p = px[y * W + x], q = px[y * W + x + 1], r = px[(y + 1) * W + x];
            int dx = Math.abs(Color.red(p) - Color.red(q)) + Math.abs(Color.green(p) - Color.green(q)) + Math.abs(Color.blue(p) - Color.blue(q));
            int dy = Math.abs(Color.red(p) - Color.red(r)) + Math.abs(Color.green(p) - Color.green(r)) + Math.abs(Color.blue(p) - Color.blue(r));
            if (dx > 60 || dy > 60) edges++;
        }
        return edges < 15; // sin bordes nítidos = sin logo (color liso o degradado)
    }

    class Bridge {
        @JavascriptInterface
        public String apps() {
            PackageManager pm = getPackageManager();
            JSONArray arr = new JSONArray();
            Set<String> seen = new HashSet<>();
            String[] cats = {Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER};
            for (String cat : cats) {
                Intent q = new Intent(Intent.ACTION_MAIN).addCategory(cat);
                List<ResolveInfo> list = pm.queryIntentActivities(q, 0);
                for (ResolveInfo ri : list) {
                    String pkg = ri.activityInfo.packageName;
                    if (pkg.equals(getPackageName()) || !seen.add(pkg)) continue;
                    try {
                        JSONObject o = new JSONObject();
                        ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                        // De la lista de "apps de teléfono" solo las que instalaste tú (no las internas del sistema)
                        if (cat.equals(Intent.CATEGORY_LAUNCHER) && (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) { seen.remove(pkg); continue; }
                        o.put("pkg", pkg);
                        o.put("name", String.valueOf(ri.loadLabel(pm)));
                        String key = pkg + "@" + ai.sourceDir;
                        String img = imageCache.get(key);
                        if (img == null) {
                            Drawable d = ri.activityInfo.loadBanner(pm);
                            if (d == null) d = pm.getApplicationBanner(ai);
                            if (d != null && !isFlat(d)) img = "B|" + encode(d, 320, 180);
                            else {
                                Bitmap ib = render(bigIcon(pm, ri, ai), 192, 192);
                                String bg = fullBleedColor(ib);
                                img = (bg != null ? "F" + bg : "I") + "|" + dataUrl(ib);
                            }
                            imageCache.put(key, img);
                        }
                        int bar = img.indexOf('|');
                        o.put("img", img.substring(bar + 1));
                        o.put("banner", img.charAt(0) == 'B');
                        if (img.charAt(0) == 'F') o.put("bg", img.substring(1, bar));
                        arr.put(o);
                    } catch (Exception ignored) { }
                }
            }
            return arr.toString();
        }

        @JavascriptInterface
        public boolean launch(String pkg) {
            try {
                PackageManager pm = getPackageManager();
                Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
                if (i == null) i = pm.getLaunchIntentForPackage(pkg);
                if (i == null) return false;
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        /** Abre una pantalla concreta, p. ej. "com.amazon.tv.settings.v2/.tv.network.NetworkActivity". */
        @JavascriptInterface
        public boolean openComponent(String flat) {
            try {
                android.content.ComponentName cn = android.content.ComponentName.unflattenFromString(flat);
                if (cn == null) return false;
                startActivity(new Intent(Intent.ACTION_MAIN).setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        /** Abre el diálogo del sistema "¿Desinstalar esta app?" (el usuario confirma ahí). */
        @JavascriptInterface
        public boolean uninstall(String pkg) {
            try {
                if (pkg == null || pkg.equals(getPackageName())) return false;
                startActivity(new Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:" + pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public boolean openSettings() {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        /** Última app usada en 3 días (sin contar inicios ni ajustes). Requiere GET_USAGE_STATS. */
        @JavascriptInterface
        public String lastApp() {
            try {
                UsageStatsManager um = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
                long now = System.currentTimeMillis();
                List<UsageStats> st = um.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 3 * 86400000L, now);
                Set<String> skip = new HashSet<>(HOMES);
                skip.addAll(PASSING);
                skip.add(getPackageName());
                // paneles y utilidades: no son "algo que estabas viendo"
                skip.addAll(Arrays.asList("com.amazon.smarthomemapviewapp", "com.amazon.tv.livetv", "com.esaba.downloader",
                        "com.ionitech.airscreen", "com.amazon.whasettings", "com.amazon.firetv.troubleshooting", "com.amazon.venezia"));
                PackageManager pm = getPackageManager();
                UsageStats best = null;
                for (UsageStats u : st) {
                    if (skip.contains(u.getPackageName()) || u.getTotalTimeInForeground() < 20000) continue;
                    if (pm.getLaunchIntentForPackage(u.getPackageName()) == null
                            && pm.getLeanbackLaunchIntentForPackage(u.getPackageName()) == null) continue;
                    if (best == null || u.getLastTimeUsed() > best.getLastTimeUsed()) best = u;
                }
                if (best == null) return "";
                JSONObject o = new JSONObject();
                o.put("pkg", best.getPackageName());
                o.put("last", best.getLastTimeUsed());
                return o.toString();
            } catch (Exception e) {
                return "";
            }
        }

        /** Las últimas n apps usadas (3 días), de la más reciente a la más vieja: [{pkg,last}]. */
        @JavascriptInterface
        public String lastApps(int n) {
            try {
                UsageStatsManager um = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
                long now = System.currentTimeMillis();
                Set<String> skip = new HashSet<>(HOMES);
                skip.addAll(PASSING);
                skip.add(getPackageName());
                skip.addAll(Arrays.asList("com.amazon.smarthomemapviewapp", "com.amazon.tv.livetv", "com.esaba.downloader",
                        "com.ionitech.airscreen", "com.amazon.whasettings", "com.amazon.firetv.troubleshooting", "com.amazon.venezia"));
                Map<String, Long> last = new HashMap<>();
                PackageManager pm = getPackageManager();
                for (UsageStats u : um.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 3 * 86400000L, now)) {
                    String p = u.getPackageName();
                    if (skip.contains(p) || u.getTotalTimeInForeground() < 20000) continue;
                    if (pm.getLaunchIntentForPackage(p) == null && pm.getLeanbackLaunchIntentForPackage(p) == null) continue;
                    Long t = last.get(p);
                    if (t == null || u.getLastTimeUsed() > t) last.put(p, u.getLastTimeUsed());
                }
                List<Map.Entry<String, Long>> es = new ArrayList<>(last.entrySet());
                java.util.Collections.sort(es, new java.util.Comparator<Map.Entry<String, Long>>() {
                    public int compare(Map.Entry<String, Long> a, Map.Entry<String, Long> b) { return Long.compare(b.getValue(), a.getValue()); }
                });
                JSONArray out = new JSONArray();
                for (int i = 0; i < es.size() && i < n; i++) out.put(new JSONObject().put("pkg", es.get(i).getKey()).put("last", es.get(i).getValue()));
                return out.toString();
            } catch (Exception e) {
                return "[]";
            }
        }

        @JavascriptInterface
        public String config() {
            JSONObject o = new JSONObject();
            try {
                o.put("city", prefs.getString("city", ""));
                o.put("lat", prefs.getString("lat", ""));
                o.put("lon", prefs.getString("lon", ""));
                o.put("local", usingLocal);
                o.put("version", BuildInfo.VERSION);
            } catch (Exception ignored) { }
            return o.toString();
        }

        /** Guardado propio de la app: el orden de apps es el mismo en línea y sin conexión. */
        @JavascriptInterface
        public String get(String key) { return prefs.getString("js." + key, null); }

        @JavascriptInterface
        public void set(String key, String value) { prefs.edit().putString("js." + key, value).apply(); }

        /* ---------- calendario ---------- */
        @JavascriptInterface public String calendar() { return cal.json(); }
        @JavascriptInterface public String calSetup() { return cal.startSetup(); }
        @JavascriptInterface public String calStatus() { return cal.setupStatus(); }
        @JavascriptInterface public void calStopSetup() { cal.stopSetup(); }
        @JavascriptInterface public void calRefresh() { cal.syncNow(); }
        @JavascriptInterface public void calDisconnect() { cal.disconnect(); }

        /* ---------- lo que se reproduce (título, portada, minuto) ---------- */
        @JavascriptInterface public String nowPlaying(String pkg) { return MediaListener.json(MainActivity.this, pkg); }
        @JavascriptInterface public boolean mediaAccess() { return MediaListener.enabled(MainActivity.this); }

        @JavascriptInterface
        public void reload() {
            runOnUiThread(new Runnable() { public void run() { loadRemote(); } });
        }
    }
}

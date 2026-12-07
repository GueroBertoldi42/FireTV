package app.firetv.home;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Recibe la cuenta de calendario desde la Mac por ADB, sin abrir nada en pantalla:
 *   adb shell am broadcast -n app.firetv.home/.CalImportReceiver -a app.firetv.home.CAL_IMPORT --es data <base64>
 * Protegido con android.permission.DUMP: solo ADB (shell) lo puede mandar, ninguna app normal.
 */
public class CalImportReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        try {
            // Token de solo lectura del watchlist ("Para ver"): lo lee la página con TV.get("wlToken").
            //   adb shell am broadcast -n app.firetv.home/.CalImportReceiver --es wl_token <token>   (--ez wl_clear true para quitarlo)
            if (i.hasExtra("wl_token") || i.getBooleanExtra("wl_clear", false)) {
                android.content.SharedPreferences.Editor e = c.getSharedPreferences("inicio", Context.MODE_PRIVATE).edit();
                String t = i.getStringExtra("wl_token");
                if (t != null && t.matches("[0-9a-f]{32,128}")) e.putString("js.wlToken", t); else e.remove("js.wlToken");
                e.apply();
                setResultData(t != null ? "wl ok" : "wl borrado");
                return;
            }
            if (i.getBooleanExtra("disconnect", false)) {
                new CalendarStore(c).disconnect();
                setResultData("desconectado");
                return;
            }
            String data = i.getStringExtra("data");
            JSONObject o = new JSONObject(new String(Base64.decode(data, Base64.DEFAULT), StandardCharsets.UTF_8));
            JSONArray a = o.getJSONArray("cals");
            List<CalDav.Cal> cals = new ArrayList<>();
            for (int k = 0; k < a.length(); k++) {
                JSONObject x = a.getJSONObject(k);
                cals.add(new CalDav.Cal(x.getString("href"), x.optString("name"), x.optString("color")));
            }
            new CalendarStore(c).save(o.getString("user"), o.getString("pass"), cals);
            setResultData("ok " + cals.size());
        } catch (Exception e) {
            Log.w("Inicio", "No se pudo importar el calendario: " + e.getClass().getSimpleName());
            setResultData("error");
        }
    }
}

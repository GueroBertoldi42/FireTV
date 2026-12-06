import app.firetv.home.CalDav;
import app.firetv.home.CalSetupServer;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/** Conecta el calendario de iCloud desde la Mac y guarda el resultado en el llavero (nunca en archivos ni en pantalla). */
public class ConectarMac {
    static final String SERVICE = "FireTV · calendario iCloud";

    public static void main(String[] a) throws Exception {
        final Object done = new Object();
        final boolean[] ok = {false};
        CalSetupServer s = new CalSetupServer(CalDav.ICLOUD, new CalSetupServer.Listener() {
            public void saved(String user, String pass, List<CalDav.Cal> chosen) {
                try {
                    StringBuilder j = new StringBuilder("{\"user\":").append(q(user)).append(",\"pass\":").append(q(pass)).append(",\"cals\":[");
                    for (int i = 0; i < chosen.size(); i++) {
                        CalDav.Cal c = chosen.get(i);
                        if (i > 0) j.append(',');
                        j.append("{\"href\":").append(q(c.href)).append(",\"name\":").append(q(c.name)).append(",\"color\":").append(q(c.color)).append('}');
                    }
                    String blob = Base64.getEncoder().encodeToString(j.append("]}").toString().getBytes(StandardCharsets.UTF_8));
                    Process p = new ProcessBuilder("/usr/bin/security", "add-generic-password", "-U", "-s", SERVICE, "-a", "firetv", "-w", blob)
                            .redirectErrorStream(true).start();
                    ok[0] = p.waitFor() == 0;
                    StringBuilder names = new StringBuilder();
                    for (CalDav.Cal c : chosen) names.append(names.length() > 0 ? ", " : "").append(c.name);
                    System.out.println(ok[0] ? "✓ Guardado en el llavero: " + chosen.size() + " calendario(s): " + names : "✗ No se pudo guardar en el llavero");
                } catch (Exception e) {
                    System.out.println("✗ Error al guardar: " + e.getClass().getSimpleName());
                }
                synchronized (done) { done.notifyAll(); }
            }
        }, true);
        String url = s.start();
        System.out.println("URL " + url);
        new ProcessBuilder("/usr/bin/open", url).start();
        synchronized (done) { done.wait(10 * 60 * 1000L); }
        Thread.sleep(2000);
        if (!ok[0]) System.out.println("Sin conectar (se cerró o pasó el tiempo).");
        System.exit(0);
    }

    static String q(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }
}

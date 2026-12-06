package app.firetv.home;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Página temporal en la red de casa para conectar el calendario desde el iPhone.
 * Solo existe mientras la ventana "Conectar" está abierta en la tele (máx. 10 min),
 * la dirección lleva un código aleatorio y la contraseña nunca se guarda en texto plano
 * (eso lo hace CalendarStore con la llave del sistema).
 */
public final class CalSetupServer {
    public interface Listener {
        /** Se llamó cuando el usuario eligió sus calendarios en el teléfono. */
        void saved(String user, String pass, List<CalDav.Cal> chosen);
    }

    public static final String WAITING = "waiting", CHECKING = "checking", CHOOSING = "choosing", DONE = "done", CLOSED = "closed";
    private static final long LIFETIME_MS = 10 * 60 * 1000L;
    private static final int MAX_FAILS = 8;

    private final String caldavBase;
    private final Listener listener;
    private final String token;
    private ServerSocket server;
    private volatile String state = CLOSED, error = "";
    private int fails;
    private String pendingUser, pendingPass;
    private List<CalDav.Cal> pendingCals = Collections.emptyList();

    private final boolean onMac;

    public CalSetupServer(String caldavBase, Listener l) { this(caldavBase, l, false); }

    /** onMac = página solo en esta computadora (127.0.0.1), para conectar sin usar la tele. */
    public CalSetupServer(String caldavBase, Listener l, boolean onMac) {
        this.onMac = onMac;
        this.caldavBase = caldavBase;
        this.listener = l;
        SecureRandom r = new SecureRandom();
        String abc = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        StringBuilder t = new StringBuilder();
        for (int i = 0; i < 6; i++) t.append(abc.charAt(r.nextInt(abc.length())));
        token = t.toString();
    }

    public String state() { return state; }
    public String error() { return error; }
    public String code() { return token.substring(0, 3) + "-" + token.substring(3); }

    /** Arranca y devuelve la dirección para el teléfono (o null si no hay red). */
    public synchronized String start() throws IOException {
        String ip = onMac ? "127.0.0.1" : lanAddress();
        if (ip == null) return null;
        for (int port = 8080; port <= 8090 && server == null; port++) {
            try { server = onMac ? new ServerSocket(port, 8, InetAddress.getLoopbackAddress()) : new ServerSocket(port, 8); } catch (IOException ignored) { }
        }
        if (server == null) throw new IOException("Sin puerto libre");
        state = WAITING;
        final ServerSocket ss = server;
        final long until = System.currentTimeMillis() + LIFETIME_MS;
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    ss.setSoTimeout(5000);
                    while (!ss.isClosed() && System.currentTimeMillis() < until) {
                        try {
                            final Socket s = ss.accept();
                            new Thread(new Runnable() { public void run() { handle(s); } }, "cal-setup-req").start();
                        } catch (java.net.SocketTimeoutException ignored) { }
                    }
                } catch (IOException ignored) {
                } finally {
                    stop();
                }
            }
        }, "cal-setup");
        t.setDaemon(true);
        t.start();
        return "http://" + ip + ":" + server.getLocalPort() + "/" + token;
    }

    public synchronized void stop() {
        if (!DONE.equals(state)) state = CLOSED;
        pendingPass = null;
        try { if (server != null) server.close(); } catch (IOException ignored) { }
        server = null;
    }

    /* ------------------------------ peticiones ------------------------------ */

    private void handle(Socket s) {
        try {
            s.setSoTimeout(30000);
            InputStream in = s.getInputStream();
            String line = readLine(in);
            String[] parts = line.split(" ");
            if (parts.length < 2) return;
            String method = parts[0], path = parts[1];
            int len = 0;
            for (String h; !(h = readLine(in)).isEmpty(); ) {
                if (h.toLowerCase(Locale.ROOT).startsWith("content-length:")) len = Integer.parseInt(h.substring(15).trim());
            }
            if (len > 65536) { send(s, 413, "text/plain", "Demasiado grande"); return; }
            byte[] body = new byte[len];
            for (int r = 0; r < len; ) { int n = in.read(body, r, len - r); if (n < 0) break; r += n; }
            Map<String, String> form = parseForm(new String(body, StandardCharsets.UTF_8));

            String root = "/" + token;
            if (method.equals("GET") && (path.equals(root) || path.equals(root + "/"))) {
                send(s, 200, "text/html; charset=utf-8", onMac ? PAGE
                        .replace("Esta página vive en tu Fire TV, dentro de tu red de casa, y se cierra sola en unos minutos. La contraseña de app se guarda cifrada solo en la tele.",
                                "Esta página vive solo en tu Mac y se cierra sola en unos minutos. La contraseña de app se guarda en el llavero de tu Mac y luego, cifrada, solo en la tele.")
                        .replace("Ya puedes cerrar esta página. Tus eventos aparecerán en la tele en unos segundos.",
                                "Quedó guardado en el llavero de tu Mac. Se pasa a la tele cuando la actualicemos, sin abrir nada en pantalla. Ya puedes cerrar esta pestaña.") : PAGE);
            } else if (method.equals("POST") && path.equals(root + "/connect")) {
                connect(s, form.get("user"), form.get("pass"));
            } else if (method.equals("POST") && path.equals(root + "/save")) {
                save(s, form.get("cals"));
            } else {
                send(s, 404, "text/plain; charset=utf-8", "No encontrado. Abre la dirección que muestra la tele.");
            }
        } catch (Exception ignored) {
        } finally {
            try { s.close(); } catch (IOException ignored) { }
        }
    }

    private void connect(Socket s, String user, String pass) throws IOException {
        if (user == null || pass == null || user.trim().isEmpty() || pass.trim().isEmpty()) {
            send(s, 400, "application/json", json("error", "Escribe tu Apple ID y la contraseña de app."));
            return;
        }
        state = CHECKING;
        error = "";
        try {
            List<CalDav.Cal> cals = new CalDav(caldavBase, user.trim(), pass.trim().replace(" ", "")).calendars();
            if (cals.isEmpty()) throw new CalDav.CalError("Tu cuenta no tiene calendarios.");
            synchronized (this) { pendingUser = user.trim(); pendingPass = pass.trim().replace(" ", ""); pendingCals = cals; }
            state = CHOOSING;
            StringBuilder b = new StringBuilder("{\"calendars\":[");
            for (int i = 0; i < cals.size(); i++) {
                if (i > 0) b.append(',');
                b.append("{\"id\":").append(i).append(",\"name\":").append(q(cals.get(i).name)).append(",\"color\":").append(q(cals.get(i).color)).append('}');
            }
            send(s, 200, "application/json", b.append("]}").toString());
        } catch (CalDav.CalError e) {
            fail(s, e.getMessage());
        } catch (Exception e) {
            fail(s, "No pude conectar con iCloud. Revisa el internet de la tele.");
        }
    }

    private void fail(Socket s, String msg) throws IOException {
        error = msg;
        state = WAITING;
        if (++fails >= MAX_FAILS) { send(s, 429, "application/json", json("error", "Demasiados intentos. Vuelve a abrir Conectar en la tele.")); stop(); return; }
        send(s, 200, "application/json", json("error", msg));
    }

    private void save(Socket s, String ids) throws IOException {
        List<CalDav.Cal> chosen = new ArrayList<>();
        String user, pass;
        synchronized (this) {
            user = pendingUser;
            pass = pendingPass;
            if (ids != null) for (String id : ids.split(",")) {
                try { chosen.add(pendingCals.get(Integer.parseInt(id.trim()))); } catch (Exception ignored) { }
            }
        }
        if (user == null || pass == null) { send(s, 400, "application/json", json("error", "Primero conecta tu cuenta.")); return; }
        if (chosen.isEmpty()) { send(s, 200, "application/json", json("error", "Elige al menos un calendario.")); return; }
        listener.saved(user, pass, chosen);
        state = DONE;
        send(s, 200, "application/json", "{\"ok\":true}");
        new Thread(new Runnable() { public void run() { try { Thread.sleep(1500); } catch (InterruptedException ignored) { } stop(); } }).start();
    }

    /* ------------------------------ utilidades ------------------------------ */

    static String lanAddress() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof java.net.Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    private static Map<String, String> parseForm(String s) {
        Map<String, String> m = new HashMap<>();
        for (String kv : s.split("&")) {
            int eq = kv.indexOf('=');
            if (eq <= 0) continue;
            try { m.put(URLDecoder.decode(kv.substring(0, eq), "UTF-8"), URLDecoder.decode(kv.substring(eq + 1), "UTF-8")); } catch (Exception ignored) { }
        }
        return m;
    }

    static String q(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : (s == null ? "" : s).toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }

    private static String json(String k, String v) { return "{" + q(k) + ":" + q(v) + "}"; }

    private static void send(Socket s, int code, String type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + code + " OK\r\nContent-Type: " + type + "\r\nContent-Length: " + b.length
                + "\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n";
        OutputStream o = s.getOutputStream();
        o.write(head.getBytes(StandardCharsets.UTF_8));
        o.write(b);
        o.flush();
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1 && c != '\n') { if (c != '\r') b.write(c); if (b.size() > 8192) throw new IOException("Línea muy larga"); }
        return b.toString("UTF-8");
    }

    /* ------------------------------ página del teléfono ------------------------------ */

    static final String PAGE = "<!DOCTYPE html><html lang=\"es\"><head><meta charset=\"utf-8\">"
        + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><meta name=\"robots\" content=\"noindex\">"
        + "<title>Conectar calendario · Fire TV</title><style>"
        + ":root{color-scheme:dark}*{box-sizing:border-box}body{margin:0;background:#0b1020;color:#eef2f8;font:17px/1.5 -apple-system,system-ui,sans-serif}"
        + "main{max-width:480px;margin:0 auto;padding:28px 20px 60px}h1{font-size:28px;line-height:1.15;margin:8px 0 6px;letter-spacing:-.02em}"
        + "p{color:#a9b4c6;margin:0 0 18px}.card{background:#151c2e;border:1px solid #26314a;border-radius:16px;padding:18px;margin:0 0 16px}"
        + "label{display:block;font-weight:600;margin:0 0 6px}input[type=email],input[type=password],input[type=text]{width:100%;font:inherit;color:inherit;background:#0b1020;border:1px solid #33405e;border-radius:12px;padding:13px 14px;margin:0 0 14px}"
        + "input:focus{outline:2px solid #6aa7ff;outline-offset:1px}button{width:100%;font-family:inherit;font-size:17px;font-weight:600;line-height:1;color:#04101f;background:#6aa7ff;border:0;border-radius:12px;padding:15px;cursor:pointer}"
        + "button[disabled]{opacity:.5}.err{color:#ff8a80;min-height:1.5em;margin:10px 0 0}.steps{margin:0;padding-left:20px;color:#a9b4c6}.steps li{margin:0 0 6px}"
        + ".cal{display:flex;align-items:center;gap:12px;padding:12px 4px;border-top:1px solid #26314a}.cal:first-child{border-top:0}.cal i{width:12px;height:12px;border-radius:50%;flex:none}"
        + ".cal span{flex:1}.cal input{width:22px;height:22px;accent-color:#30d158}.hide{display:none}.ok{font-size:56px;margin:10px 0}small{color:#7f8aa0}"
        + "</style></head><body><main>"
        + "<section id=\"s1\"><h1>Conecta tu calendario de iCloud</h1><p>Los eventos aparecerán en el inicio de tu Fire TV, incluidos los calendarios que te comparten.</p>"
        + "<div class=\"card\"><b>Antes: crea una contraseña de app</b><ol class=\"steps\"><li>En el iPhone: Ajustes → tu nombre → Inicio de sesión y seguridad.</li>"
        + "<li>Contraseñas específicas de app → <b>+</b> → llámala “Fire TV”.</li><li>Cópiala y pégala aquí abajo. Tu contraseña real nunca se usa y esta la puedes revocar cuando quieras.</li></ol></div>"
        + "<form id=\"f1\" class=\"card\" autocomplete=\"on\"><label for=\"u\">Apple ID</label><input id=\"u\" name=\"user\" type=\"email\" autocomplete=\"username\" required placeholder=\"tu@icloud.com\">"
        + "<label for=\"p\">Contraseña de app</label><input id=\"p\" name=\"pass\" type=\"password\" autocomplete=\"off\" required placeholder=\"xxxx-xxxx-xxxx-xxxx\">"
        + "<button id=\"b1\">Conectar</button><p class=\"err\" id=\"e1\" role=\"alert\"></p></form>"
        + "<p><small>Esta página vive en tu Fire TV, dentro de tu red de casa, y se cierra sola en unos minutos. La contraseña de app se guarda cifrada solo en la tele.</small></p></section>"
        + "<section id=\"s2\" class=\"hide\"><h1>Elige tus calendarios</h1><p>Los que actives se verán en la tele.</p><div class=\"card\" id=\"list\"></div>"
        + "<button id=\"b2\">Guardar</button><p class=\"err\" id=\"e2\" role=\"alert\"></p></section>"
        + "<section id=\"s3\" class=\"hide\"><div class=\"ok\">✓</div><h1>¡Listo!</h1><p>Ya puedes cerrar esta página. Tus eventos aparecerán en la tele en unos segundos.</p></section>"
        + "</main><script>"
        + "var B=location.pathname.replace(/\\/$/,'');function $(i){return document.getElementById(i)}"
        + "function post(u,d){return fetch(B+u,{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:new URLSearchParams(d).toString()}).then(function(r){return r.json()})}"
        + "function esc(s){var d=document.createElement('div');d.textContent=s;return d.innerHTML}"
        + "$('f1').onsubmit=function(e){e.preventDefault();$('b1').disabled=true;$('b1').textContent='Conectando…';$('e1').textContent='';"
        + "post('/connect',{user:$('u').value,pass:$('p').value}).then(function(j){if(j.error){$('e1').textContent=j.error;return}"
        + "$('list').innerHTML=j.calendars.map(function(c){return '<label class=\"cal\"><i style=\"background:'+esc(c.color)+'\"></i><span>'+esc(c.name)+'</span><input type=\"checkbox\" value=\"'+c.id+'\" checked></label>'}).join('');"
        + "$('s1').classList.add('hide');$('s2').classList.remove('hide')}).catch(function(){$('e1').textContent='Se perdió la conexión con la tele. Vuelve a escanear el código.'})"
        + ".then(function(){$('b1').disabled=false;$('b1').textContent='Conectar'})};"
        + "$('b2').onclick=function(){var ids=[].slice.call(document.querySelectorAll('#list input:checked')).map(function(x){return x.value}).join(',');"
        + "$('b2').disabled=true;post('/save',{cals:ids}).then(function(j){if(j.error){$('e2').textContent=j.error;$('b2').disabled=false;return}"
        + "$('s2').classList.add('hide');$('s3').classList.remove('hide')}).catch(function(){$('e2').textContent='Se perdió la conexión con la tele.';$('b2').disabled=false})};"
        + "</script></body></html>";
}

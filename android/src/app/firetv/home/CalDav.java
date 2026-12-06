package app.firetv.home;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

import javax.net.ssl.SSLSocketFactory;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Cliente CalDAV mínimo (iCloud): encuentra los calendarios de la cuenta y trae los eventos.
 * Sin dependencias de Android, para poder probarlo en la Mac.
 */
public final class CalDav {
    public static final String ICLOUD = "https://caldav.icloud.com/";
    private static final String DAV = "DAV:", CAL = "urn:ietf:params:xml:ns:caldav", APPLE = "http://apple.com/ns/ical/";

    public static final class Cal {
        public String href, name, color;
        public Cal(String h, String n, String c) { href = h; name = n; color = c; }
    }

    public static final class Event {
        public String title, location, calName, color;
        public long start, end;
        public boolean allDay;
    }

    /** Error para mostrar en el teléfono, ya en español. */
    public static final class CalError extends Exception {
        public CalError(String m) { super(m); }
    }

    private final String base, auth;

    public CalDav(String base, String user, String pass) {
        this.base = base;
        this.auth = "Basic " + Base64.getEncoder().encodeToString((user + ":" + pass).getBytes(StandardCharsets.UTF_8));
    }

    /* ------------------------------ descubrimiento ------------------------------ */

    public List<Cal> calendars() throws IOException, CalError {
        String principal = firstHref(propfind(base, "0",
                "<d:propfind xmlns:d=\"DAV:\"><d:prop><d:current-user-principal/></d:prop></d:propfind>"), "current-user-principal");
        if (principal == null) throw new CalError("El servidor no devolvió tu cuenta.");
        String pUrl = resolve(base, principal);
        String home = firstHref(propfind(pUrl, "0",
                "<d:propfind xmlns:d=\"DAV:\" xmlns:c=\"" + CAL + "\"><d:prop><c:calendar-home-set/></d:prop></d:propfind>"), "calendar-home-set");
        if (home == null) throw new CalError("No encontré tus calendarios.");
        String hUrl = resolve(pUrl, home);
        Document d = propfind(hUrl, "1",
                "<d:propfind xmlns:d=\"DAV:\" xmlns:c=\"" + CAL + "\" xmlns:a=\"" + APPLE + "\"><d:prop>"
                        + "<d:resourcetype/><d:displayname/><a:calendar-color/><c:supported-calendar-component-set/>"
                        + "</d:prop></d:propfind>");
        List<Cal> out = new ArrayList<>();
        NodeList rs = d.getElementsByTagNameNS(DAV, "response");
        for (int i = 0; i < rs.getLength(); i++) {
            Element r = (Element) rs.item(i);
            Element rt = child(r, DAV, "resourcetype");
            if (rt == null || rt.getElementsByTagNameNS(CAL, "calendar").getLength() == 0) continue;
            Element comps = child(r, CAL, "supported-calendar-component-set");
            if (comps != null && !comps.getTextContent().contains("VEVENT") && !hasComp(comps, "VEVENT")) continue;
            String href = text(child(r, DAV, "href"));
            String name = text(child(r, DAV, "displayname"));
            String color = text(child(r, APPLE, "calendar-color"));
            if (href == null) continue;
            if (color != null && color.length() == 9) color = color.substring(0, 7); // #RRGGBBAA → #RRGGBB
            out.add(new Cal(resolve(hUrl, href), name == null || name.isEmpty() ? "Calendario" : name, color == null ? "#0a84ff" : color));
        }
        return out;
    }

    private static boolean hasComp(Element set, String name) {
        NodeList c = set.getElementsByTagNameNS(CAL, "comp");
        for (int i = 0; i < c.getLength(); i++) if (name.equals(((Element) c.item(i)).getAttribute("name"))) return true;
        return false;
    }

    /* ------------------------------ eventos ------------------------------ */

    public List<Event> events(Cal cal, long from, long to) throws IOException, CalError {
        String s = utc(from), e = utc(to);
        String body = "<c:calendar-query xmlns:d=\"DAV:\" xmlns:c=\"" + CAL + "\"><d:prop><c:calendar-data>"
                + "<c:expand start=\"" + s + "\" end=\"" + e + "\"/></c:calendar-data></d:prop>"
                + "<c:filter><c:comp-filter name=\"VCALENDAR\"><c:comp-filter name=\"VEVENT\">"
                + "<c:time-range start=\"" + s + "\" end=\"" + e + "\"/></c:comp-filter></c:comp-filter></c:filter></c:calendar-query>";
        Document d = xml(request("REPORT", cal.href, "1", body));
        List<Event> out = new ArrayList<>();
        NodeList data = d.getElementsByTagNameNS(CAL, "calendar-data");
        for (int i = 0; i < data.getLength(); i++) {
            for (Event ev : parseIcs(data.item(i).getTextContent())) {
                if (ev.end <= from || ev.start >= to) continue;
                ev.calName = cal.name;
                ev.color = cal.color;
                out.add(ev);
            }
        }
        return out;
    }

    /** Eventos de varios calendarios, ordenados por hora. */
    public List<Event> events(List<Cal> cals, long from, long to) throws IOException, CalError {
        List<Event> all = new ArrayList<>();
        for (Cal c : cals) all.addAll(events(c, from, to));
        Collections.sort(all, new java.util.Comparator<Event>() {
            public int compare(Event a, Event b) {
                return a.start != b.start ? Long.compare(a.start, b.start) : Boolean.compare(!a.allDay, !b.allDay);
            }
        });
        return all;
    }

    /* ------------------------------ iCalendar ------------------------------ */

    static List<Event> parseIcs(String ics) {
        List<Event> out = new ArrayList<>();
        String unfolded = ics.replace("\r\n", "\n").replace("\n ", "").replace("\n\t", "");
        Event ev = null;
        for (String line : unfolded.split("\n")) {
            if (line.equals("BEGIN:VEVENT")) { ev = new Event(); continue; }
            if (line.equals("END:VEVENT")) {
                if (ev != null && ev.start > 0) {
                    if (ev.end <= ev.start) ev.end = ev.start + (ev.allDay ? 86400000L : 3600000L);
                    out.add(ev);
                }
                ev = null;
                continue;
            }
            if (ev == null) continue;
            int colon = line.indexOf(':');
            if (colon < 0) continue;
            String head = line.substring(0, colon), val = line.substring(colon + 1);
            String name = head.contains(";") ? head.substring(0, head.indexOf(';')) : head;
            Map<String, String> params = params(head);
            switch (name) {
                case "SUMMARY": ev.title = unescape(val); break;
                case "LOCATION": ev.location = unescape(val); break;
                case "DTSTART":
                    ev.allDay = "DATE".equals(params.get("VALUE")) || val.length() == 8;
                    ev.start = parseDate(val, params.get("TZID"));
                    break;
                case "DTEND": ev.end = parseDate(val, params.get("TZID")); break;
                default: break;
            }
        }
        return out;
    }

    private static Map<String, String> params(String head) {
        Map<String, String> m = new LinkedHashMap<>();
        String[] parts = head.split(";");
        for (int i = 1; i < parts.length; i++) {
            int eq = parts[i].indexOf('=');
            if (eq > 0) m.put(parts[i].substring(0, eq).toUpperCase(Locale.ROOT), parts[i].substring(eq + 1).replace("\"", ""));
        }
        return m;
    }

    static long parseDate(String v, String tzid) {
        try {
            if (v.length() == 8) { // día completo: medianoche local
                SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd", Locale.ROOT);
                f.setTimeZone(TimeZone.getDefault());
                return f.parse(v).getTime();
            }
            SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.ROOT);
            if (v.endsWith("Z")) { f.setTimeZone(TimeZone.getTimeZone("UTC")); v = v.substring(0, v.length() - 1); }
            else f.setTimeZone(tzid != null ? TimeZone.getTimeZone(tzid) : TimeZone.getDefault());
            return f.parse(v).getTime();
        } catch (Exception e) {
            return 0;
        }
    }

    private static String unescape(String s) {
        return s.replace("\\n", " ").replace("\\N", " ").replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\").trim();
    }

    private static String utc(long t) {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(t));
    }

    /* ------------------------------ XML ------------------------------ */

    private Document propfind(String url, String depth, String body) throws IOException, CalError {
        return xml(request("PROPFIND", url, depth, body));
    }

    private static Document xml(byte[] b) throws CalError {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setExpandEntityReferences(false);
            return f.newDocumentBuilder().parse(new ByteArrayInputStream(b));
        } catch (Exception e) {
            throw new CalError("Respuesta del servidor que no entiendo.");
        }
    }

    private static String firstHref(Document d, String prop) {
        NodeList n = d.getElementsByTagNameNS("*", prop);
        if (n.getLength() == 0) return null;
        NodeList h = ((Element) n.item(0)).getElementsByTagNameNS(DAV, "href");
        return h.getLength() == 0 ? null : h.item(0).getTextContent().trim();
    }

    private static Element child(Element parent, String ns, String name) {
        NodeList n = parent.getElementsByTagNameNS(ns, name);
        return n.getLength() == 0 ? null : (Element) n.item(0);
    }

    private static String text(Node n) { return n == null ? null : n.getTextContent().trim(); }

    static String resolve(String base, String href) { return URI.create(base).resolve(href).toString(); }

    /* ------------------------------ HTTP ------------------------------ */
    // HttpURLConnection no permite PROPFIND ni REPORT en Android, así que hablamos HTTP/1.1 directo.

    private byte[] request(String method, String url, String depth, String body) throws IOException, CalError {
        for (int hop = 0; hop < 5; hop++) {
            URI u = URI.create(url);
            boolean tls = "https".equals(u.getScheme());
            int port = u.getPort() > 0 ? u.getPort() : (tls ? 443 : 80);
            String path = u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath();
            if (u.getRawQuery() != null) path += "?" + u.getRawQuery();
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            try (Socket s = tls ? SSLSocketFactory.getDefault().createSocket(u.getHost(), port) : new Socket(u.getHost(), port)) {
                s.setSoTimeout(20000);
                String req = method + " " + path + " HTTP/1.1\r\nHost: " + u.getHost() + (u.getPort() > 0 ? ":" + port : "")
                        + "\r\nAuthorization: " + auth + "\r\nDepth: " + depth
                        + "\r\nContent-Type: application/xml; charset=utf-8\r\nContent-Length: " + payload.length
                        + "\r\nUser-Agent: InicioFireTV/1.0\r\nAccept-Encoding: identity\r\nConnection: close\r\n\r\n";
                OutputStream o = s.getOutputStream();
                o.write(req.getBytes(StandardCharsets.UTF_8));
                o.write(payload);
                o.flush();
                InputStream in = s.getInputStream();
                String status = readLine(in);
                int code = Integer.parseInt(status.split(" ")[1]);
                Map<String, String> h = new LinkedHashMap<>();
                for (String l; !(l = readLine(in)).isEmpty(); ) {
                    int c = l.indexOf(':');
                    if (c > 0) h.put(l.substring(0, c).trim().toLowerCase(Locale.ROOT), l.substring(c + 1).trim());
                }
                byte[] data = readBody(in, h);
                if (code >= 300 && code < 400 && h.containsKey("location")) { url = resolve(url, h.get("location")); continue; }
                if (code == 401 || code == 403) throw new CalError("Apple ID o contraseña de app incorrectos.");
                if (code >= 400) throw new CalError("El servidor respondió " + code + ".");
                return data;
            }
        }
        throw new CalError("Demasiadas redirecciones.");
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1 && c != '\n') if (c != '\r') b.write(c);
        if (c == -1 && b.size() == 0) throw new IOException("Conexión cerrada");
        return b.toString("UTF-8");
    }

    private static byte[] readBody(InputStream in, Map<String, String> h) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if ("chunked".equalsIgnoreCase(h.get("transfer-encoding"))) {
            while (true) {
                String size = readLine(in).trim();
                int semi = size.indexOf(';');
                int n = Integer.parseInt(semi >= 0 ? size.substring(0, semi) : size, 16);
                if (n == 0) break;
                copy(in, out, n);
                readLine(in);
            }
        } else if (h.containsKey("content-length")) {
            copy(in, out, Integer.parseInt(h.get("content-length")));
        } else {
            byte[] buf = new byte[8192];
            for (int r; (r = in.read(buf)) != -1; ) out.write(buf, 0, r);
        }
        return out.toByteArray();
    }

    private static void copy(InputStream in, ByteArrayOutputStream out, int n) throws IOException {
        byte[] buf = new byte[8192];
        while (n > 0) {
            int r = in.read(buf, 0, Math.min(buf.length, n));
            if (r == -1) throw new IOException("Respuesta incompleta");
            out.write(buf, 0, r);
            n -= r;
        }
    }
}

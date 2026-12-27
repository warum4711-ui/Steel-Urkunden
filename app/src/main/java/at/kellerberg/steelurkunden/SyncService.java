package at.kellerberg.steelurkunden;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Synchronisation im lokalen WLAN:
 *  - kleiner HTTP-Server (Port 47821) liefert die veröffentlichten Bewerbe aus und nimmt Bewerbe entgegen
 *  - Geräte finden sich über NSD/mDNS (Dienst "_steelrwe._tcp")
 */
public class SyncService {
    public static final int PORT = 47821;
    public static final String TYPE = "_steelrwe._tcp.";

    public interface Listener { void onIncoming(String id); }

    private final Context ctx;
    private final File dir;
    private final Listener listener;
    private ServerSocket server;
    private NsdManager nsd;
    private NsdManager.RegistrationListener regL;
    private NsdManager.DiscoveryListener discL;
    private WifiManager.MulticastLock lock;
    private String name = "Gerät";
    private String ownService = "";
    private final Map<String, JSONObject> peers = Collections.synchronizedMap(new LinkedHashMap<String, JSONObject>());
    private final List<String> incoming = Collections.synchronizedList(new ArrayList<String>());

    public SyncService(Context c, Listener l) {
        ctx = c.getApplicationContext();
        listener = l;
        dir = new File(ctx.getFilesDir(), "sync");
        dir.mkdirs();
    }

    public synchronized void start(String deviceName) {
        name = deviceName == null || deviceName.trim().isEmpty() ? android.os.Build.MODEL : deviceName.trim();
        if (server == null) startServer();
        stopNsd();
        startNsd();
    }

    public void stop() { stopNsd(); try { if (server != null) server.close(); } catch (Exception e) { } server = null; }

    /* ---------- Daten ---------- */
    private File f(String n) { return new File(dir, n.replaceAll("[^A-Za-z0-9_.-]", "_")); }
    public void putIndex(String json) { write(f("index.json"), json); }
    public void putBewerb(String id, String json) { write(f("bw_" + id + ".json"), json); }
    public String takeIncoming() {
        JSONArray a = new JSONArray();
        synchronized (incoming) { for (String id : incoming) { String s = read(f("in_" + id + ".json")); if (s != null) { try { JSONObject o = new JSONObject(); o.put("id", id); o.put("json", s); a.put(o); } catch (Exception e) { } } f("in_" + id + ".json").delete(); } incoming.clear(); }
        return a.toString();
    }
    public String peersJson() {
        JSONArray a = new JSONArray();
        synchronized (peers) { for (JSONObject o : peers.values()) a.put(o); }
        return a.toString();
    }
    /* WLAN-Adresse bevorzugen (nicht Mobilfunk, VPN o. Ä.) */
    private static int rank(String ifn, String ip) {
        String n = ifn == null ? "" : ifn.toLowerCase();
        if (ip.startsWith("169.254.")) return -1;
        if (n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("tun") || n.startsWith("dummy") || n.startsWith("p2p") || n.startsWith("clat") || n.startsWith("v4-")) return -1;
        int r = 0;
        if (n.startsWith("wlan") || n.startsWith("swlan") || n.startsWith("ap") || n.startsWith("eth")) r += 100;
        if (ip.startsWith("192.168.")) r += 30; else if (ip.startsWith("10.")) r += 20;
        else if (ip.matches("^172\\.(1[6-9]|2[0-9]|3[01])\\..*")) r += 20;
        return r;
    }
    public List<String> ownAddresses() {
        final Map<String, Integer> m = new LinkedHashMap<String, Integer>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress ad : Collections.list(ni.getInetAddresses()))
                    if (ad instanceof Inet4Address && !ad.isLoopbackAddress()) {
                        int r = rank(ni.getName(), ad.getHostAddress()); if (r >= 0) m.put(ad.getHostAddress(), r);
                    }
            }
        } catch (Exception e) { }
        List<String> l = new ArrayList<String>(m.keySet());
        Collections.sort(l, new java.util.Comparator<String>() { public int compare(String a, String b) { return m.get(b) - m.get(a); } });
        return l;
    }
    public String ownAddress() { List<String> l = ownAddresses(); return l.isEmpty() ? "" : l.get(0) + ":" + PORT; }
    public String ownAddressesJson() { JSONArray a = new JSONArray(); for (String x : ownAddresses()) a.put(x); return a.toString(); }

    private static void write(File f, String s) {
        try { FileOutputStream o = new FileOutputStream(f); o.write(s.getBytes(StandardCharsets.UTF_8)); o.close(); } catch (Exception e) { }
    }
    private static String read(File f) {
        if (!f.exists()) return null;
        try { FileInputStream i = new FileInputStream(f); ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[65536]; int n; while ((n = i.read(buf)) > 0) b.write(buf, 0, n); i.close(); return b.toString("UTF-8"); } catch (Exception e) { return null; }
    }

    /* ---------- HTTP-Server ---------- */
    private void startServer() {
        try {
            server = new ServerSocket(PORT);
        } catch (Exception e) { server = null; return; }
        new Thread(new Runnable() { public void run() {
            while (server != null && !server.isClosed()) {
                try { final Socket s = server.accept(); new Thread(new Runnable() { public void run() { handle(s); } }).start(); } catch (Exception e) { }
            }
        } }).start();
    }

    private void handle(Socket s) {
        try {
            s.setSoTimeout(20000);
            InputStream in = s.getInputStream();
            String line = readLine(in); if (line == null) { s.close(); return; }
            String[] p = line.split(" ");
            String method = p[0], path = p.length > 1 ? p[1] : "/";
            int len = 0; String h;
            while ((h = readLine(in)) != null && h.length() > 0) {
                int c = h.indexOf(':');
                if (c > 0 && h.substring(0, c).trim().equalsIgnoreCase("content-length")) len = Integer.parseInt(h.substring(c + 1).trim());
            }
            byte[] body = new byte[len]; int got = 0;
            while (got < len) { int n = in.read(body, got, len - got); if (n < 0) break; got += n; }
            String q = path.contains("?") ? path.substring(path.indexOf('?') + 1) : "";
            String route = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
            String id = ""; for (String kv : q.split("&")) if (kv.startsWith("id=")) id = URLDecoder.decode(kv.substring(3), "UTF-8");
            if (method.equals("OPTIONS")) { reply(s, 204, ""); return; }
            if (route.equals("/info")) {
                JSONObject o = new JSONObject(); o.put("name", name); o.put("app", "Steel_RWE"); o.put("platform", "Android");
                String idx = read(f("index.json")); o.put("bewerbe", idx == null ? new JSONArray() : new JSONArray(idx));
                reply(s, 200, o.toString()); return;
            }
            if (route.equals("/bewerb") && method.equals("GET")) {
                String b = read(f("bw_" + id + ".json")); reply(s, b == null ? 404 : 200, b == null ? "{}" : b); return;
            }
            if (route.equals("/bewerb") && method.equals("POST") && id.length() > 0) {
                write(f("in_" + id + ".json"), new String(body, StandardCharsets.UTF_8));
                if (!incoming.contains(id)) incoming.add(id);
                reply(s, 200, "{\"ok\":true}");
                if (listener != null) listener.onIncoming(id);
                return;
            }
            reply(s, 404, "{}");
        } catch (Exception e) { try { s.close(); } catch (Exception x) { } }
    }

    private static String readLine(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream(); int c;
        while ((c = in.read()) >= 0) { if (c == '\n') break; if (c != '\r') b.write(c); }
        if (c < 0 && b.size() == 0) return null;
        return b.toString("UTF-8");
    }

    private static void reply(Socket s, int code, String body) throws Exception {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String st = code == 200 ? "OK" : code == 204 ? "No Content" : "Not Found";
        String hd = "HTTP/1.1 " + code + " " + st + "\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: " + b.length
            + "\r\nAccess-Control-Allow-Origin: *\r\nAccess-Control-Allow-Methods: GET, POST, OPTIONS\r\nAccess-Control-Allow-Headers: Content-Type\r\nConnection: close\r\n\r\n";
        OutputStream o = s.getOutputStream(); o.write(hd.getBytes(StandardCharsets.UTF_8)); o.write(b); o.flush(); s.close();
    }

    /* ---------- Geräte finden (NSD/mDNS) ---------- */
    private void startNsd() {
        try {
            WifiManager w = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
            if (w != null) { lock = w.createMulticastLock("steelrwe"); lock.setReferenceCounted(false); lock.acquire(); }
        } catch (Exception e) { }
        nsd = (NsdManager) ctx.getSystemService(Context.NSD_SERVICE);
        if (nsd == null) return;
        NsdServiceInfo si = new NsdServiceInfo();
        si.setServiceName("Steel_RWE " + name);
        si.setServiceType(TYPE);
        si.setPort(PORT);
        regL = new NsdManager.RegistrationListener() {
            public void onServiceRegistered(NsdServiceInfo i) { ownService = i.getServiceName(); }
            public void onRegistrationFailed(NsdServiceInfo i, int e) { }
            public void onServiceUnregistered(NsdServiceInfo i) { }
            public void onUnregistrationFailed(NsdServiceInfo i, int e) { }
        };
        try { nsd.registerService(si, NsdManager.PROTOCOL_DNS_SD, regL); } catch (Exception e) { }
        discL = new NsdManager.DiscoveryListener() {
            public void onStartDiscoveryFailed(String t, int e) { }
            public void onStopDiscoveryFailed(String t, int e) { }
            public void onDiscoveryStarted(String t) { }
            public void onDiscoveryStopped(String t) { }
            public void onServiceFound(NsdServiceInfo i) {
                if (i.getServiceName().equals(ownService)) return;
                try {
                    nsd.resolveService(i, new NsdManager.ResolveListener() {
                        public void onResolveFailed(final NsdServiceInfo x, int e) {
                            // nur eine Auflösung gleichzeitig erlaubt – kurz warten und erneut versuchen
                            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() { public void run() { retry(x); } }, 800);
                        }
                        public void onServiceResolved(NsdServiceInfo x) {
                            if (x.getServiceName().equals(ownService)) return;
                            try {
                                JSONObject o = new JSONObject();
                                o.put("name", x.getServiceName().replaceFirst("^Steel_RWE ", ""));
                                o.put("host", x.getHost().getHostAddress());
                                o.put("port", x.getPort());
                                peers.put(x.getServiceName(), o);
                            } catch (Exception e) { }
                        }
                    });
                } catch (Exception e) { }
            }
            public void onServiceLost(NsdServiceInfo i) { peers.remove(i.getServiceName()); }
        };
        try { nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, discL); } catch (Exception e) { }
    }

    private int retries = 0;
    private void retry(NsdServiceInfo x) {
        if (nsd == null || discL == null || retries++ > 200) return;
        try { discL.onServiceFound(x); } catch (Exception e) { }
    }

    private void stopNsd() {
        if (nsd != null) {
            try { if (regL != null) nsd.unregisterService(regL); } catch (Exception e) { }
            try { if (discL != null) nsd.stopServiceDiscovery(discL); } catch (Exception e) { }
        }
        regL = null; discL = null; peers.clear();
        try { if (lock != null) lock.release(); } catch (Exception e) { }
    }
}

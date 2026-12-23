package com.brank.watchpost;
import android.content.res.AssetManager;
import org.json.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

class Hub {
  static class Cam { String name; byte[] jpg; long seen; boolean motion; List<String> cmds = new ArrayList<>(); }
  final Map<String, Cam> cams = new ConcurrentHashMap<>();
  final ServerSocket server;
  final AssetManager assets;
  final ExecutorService pool = Executors.newCachedThreadPool();

  Hub(AssetManager a) throws IOException {
    assets = a;
    server = new ServerSocket(8443);
    pool.execute(() -> {
      while (!server.isClosed()) try { Socket s = server.accept(); pool.execute(() -> serve(s)); } catch (IOException e) { }
    });
  }
  void stop() { try { server.close(); } catch (IOException e) { } pool.shutdown(); }

  static List<String> ips() {
    List<String> out = new ArrayList<>();
    try {
      for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
        if (!n.isUp() || n.isLoopback() || n.getName().matches("(rmnet|ccmni|tun|dummy).*")) continue;
        for (InetAddress a : Collections.list(n.getInetAddresses()))
          if (a instanceof Inet4Address) { if (n.getName().startsWith("wlan")) out.add(0, a.getHostAddress()); else out.add(a.getHostAddress()); }
      }
    } catch (SocketException e) { }
    return out;
  }

  static String line(InputStream in) throws IOException {
    StringBuilder b = new StringBuilder(); int c;
    while ((c = in.read()) != -1 && c != '\n') { if (c != '\r') b.append((char) c); if (b.length() > 4096) throw new IOException("long"); }
    return b.toString();
  }

  void serve(Socket s) {
    try (Socket sock = s) {
      sock.setSoTimeout(8000);
      InputStream in = new BufferedInputStream(sock.getInputStream());
      String[] req = line(in).split(" ");
      int len = 0; String h;
      while (!(h = line(in)).isEmpty()) if (h.toLowerCase(Locale.ROOT).startsWith("content-length:")) len = Integer.parseInt(h.substring(15).trim());
      if (req.length < 2 || len < 0 || len > 2000000) return;
      byte[] body = new byte[len];
      new DataInputStream(in).readFully(body);
      String[] u = req[1].split("\\?", 2);
      Map<String, String> q = new HashMap<>();
      if (u.length > 1) for (String p : u[1].split("&")) { String[] kv = p.split("=", 2); if (kv.length == 2) q.put(kv[0], URLDecoder.decode(kv[1], "UTF-8")); }
      String id = q.containsKey("id") ? q.get("id") : "", type = "application/json", path = u[0];
      byte[] res = "[]".getBytes();
      boolean post = req[0].equals("POST");
      if (req[0].equals("OPTIONS")) { }
      else if (path.equals("/")) {
        type = "text/html; charset=utf-8";
        try (InputStream f = assets.open("view.html")) { ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[8192]; int n; while ((n = f.read(b)) > 0) o.write(b, 0, n); res = o.toByteArray(); }
      } else if (path.equals("/list")) {
        JSONArray list = new JSONArray();
        for (Map.Entry<String, Cam> e : cams.entrySet()) { Cam c = e.getValue();
          list.put(new JSONObject().put("id", e.getKey()).put("name", c.name).put("motion", c.motion).put("live", System.currentTimeMillis() - c.seen < 5000)); }
        res = new JSONObject().put("ips", new JSONArray(ips())).put("cams", list).toString().getBytes("UTF-8");
      } else if (path.equals("/f") && cams.containsKey(id)) { type = "image/jpeg"; res = cams.get(id).jpg; }
      else if (post && path.equals("/frame") && id.matches("[a-z0-9]{1,12}")) {
        Cam c = cams.get(id); if (c == null) c = new Cam();
        synchronized (c) { c.name = q.containsKey("name") ? q.get("name") : "Camera"; c.jpg = body; c.seen = System.currentTimeMillis(); c.motion = "1".equals(q.get("m"));
          res = new JSONArray(c.cmds).toString().getBytes(); c.cmds.clear(); }
        cams.put(id, c);
      } else if (post && path.equals("/cmd") && cams.containsKey(id)) { Cam c = cams.get(id); synchronized (c) { c.cmds.add(q.get("c")); } }
      OutputStream out = sock.getOutputStream();
      String cors = path.equals("/frame") ? "Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Headers: Content-Type\r\n" : "";
      out.write(("HTTP/1.1 200 OK\r\nContent-Type: " + type + "\r\nContent-Length: " + res.length + "\r\nCache-Control: no-store\r\n" + cors + "Connection: close\r\n\r\n").getBytes());
      out.write(res); out.flush();
    } catch (Exception e) { }
  }
}

package com.luckypather.core;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Loopback-only HTTP mock. It never opens an outbound connection or tunnels HTTPS. */
public final class LocalProxy implements Closeable {
    public static final int DEFAULT_PORT = 18765;
    public interface Listener { void event(String message); }
    private final int requestedPort;
    private final boolean defaultPurchased;
    private final Listener listener;
    private final Map<String, Boolean> purchases = new LinkedHashMap<>();
    private volatile ServerSocket server;
    private volatile boolean running;
    private ExecutorService workers;
    private Thread acceptThread;

    public LocalProxy(int port, boolean defaultPurchased, Listener listener) { this.requestedPort = port; this.defaultPurchased = defaultPurchased; this.listener = listener; }
    public synchronized void start() throws IOException {
        if (running) return;
        if (requestedPort < 0 || requestedPort > 65535) throw new IOException("Порт должен быть от 0 до 65535");
        ServerSocket socket = new ServerSocket();
        try { socket.setReuseAddress(true); socket.bind(new InetSocketAddress("127.0.0.1", requestedPort)); }
        catch (IOException e) { socket.close(); throw e; }
        server = socket; running = true;
        workers = Executors.newFixedThreadPool(4, new ThreadFactory() { public Thread newThread(Runnable r) { Thread t = new Thread(r, "lucky-proxy-client"); t.setDaemon(true); return t; } });
        acceptThread = new Thread(new Runnable() { public void run() { accept(socket); } }, "lucky-proxy-loopback"); acceptThread.setDaemon(true); acceptThread.start();
        event("Сервер запущен: 127.0.0.1:" + port());
    }
    public int port() { ServerSocket socket = server; return socket == null ? requestedPort : socket.getLocalPort(); }
    public boolean running() { return running; }
    public synchronized void close() { running = false; if (server != null) { try { server.close(); } catch (IOException ignored) {} } if (workers != null) workers.shutdownNow(); if (acceptThread != null) acceptThread.interrupt(); event("Сервер остановлен"); }

    private void accept(ServerSocket socket) {
        while (running && !socket.isClosed()) {
            try { final Socket client = socket.accept(); workers.execute(new Runnable() { public void run() { handle(client); } }); }
            catch (IOException e) { if (running) event("Ошибка accept: " + e.getMessage()); }
            catch (java.util.concurrent.RejectedExecutionException e) { if (running) event("Сервер остановлен во время запроса"); }
        }
    }

    private void handle(Socket socket) {
        try {
            socket.setSoTimeout(5000);
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
            String line = line(in); if (line == null || line.length() == 0) return;
            String[] request = line.trim().split(" +"); if (request.length != 3) { response(socket, 400, json("error", "bad request")); return; }
            String method = request[0].toUpperCase(Locale.ROOT), target = request[1];
            int contentLength = 0; String contentType = "";
            int headerBytes = line.length();
            while (true) {
                String header = line(in); if (header == null || header.isEmpty()) break; headerBytes += header.length(); if (headerBytes > 16384) { response(socket, 431, json("error", "headers too large")); return; }
                int colon = header.indexOf(':'); if (colon < 0) continue;
                String key = header.substring(0, colon).trim().toLowerCase(Locale.ROOT), value = header.substring(colon + 1).trim();
                if (key.equals("content-length")) { try { contentLength = Integer.parseInt(value); } catch (NumberFormatException e) { response(socket, 400, json("error", "invalid content length")); return; } }
                if (key.equals("content-type")) contentType = value.toLowerCase(Locale.ROOT);
            }
            if (contentLength < 0 || contentLength > 16384) { response(socket, 413, json("error", "body too large")); return; }
            byte[] body = new byte[contentLength]; int read = 0; while (read < body.length) { int n = in.read(body, read, body.length - read); if (n < 0) break; read += n; }
            if (read != body.length) { response(socket, 400, json("error", "incomplete body")); return; }
            event(method + " " + target);
            if (method.equals("CONNECT")) { response(socket, 501, json("error", "HTTPS CONNECT не поддерживается; это локальный HTTP-мок")); return; }
            String path = target, query = "";
            if (target.startsWith("http://") || target.startsWith("https://")) { try { URI uri = new URI(target); path = uri.getRawPath(); if (path == null || path.isEmpty()) path = "/"; query = uri.getRawQuery() == null ? "" : uri.getRawQuery(); } catch (Exception e) { response(socket, 400, json("error", "bad URL")); return; } }
            else { int q = target.indexOf('?'); if (q >= 0) { path = target.substring(0, q); query = target.substring(q + 1); } }
            if (path.equals("/") && method.equals("GET")) { response(socket, 200, "{\"service\":\"Lucky Pather local mock\",\"mock\":true,\"endpoints\":[\"/health\",\"/purchase?sku=demo\",\"/purchases\"]}"); return; }
            if (path.equals("/health") && method.equals("GET")) { response(socket, 200, "{\"status\":\"ok\",\"mock\":true,\"loopback\":true}"); return; }
            if (path.equals("/purchases") && method.equals("GET")) { response(socket, 200, purchasesJson()); return; }
            if (path.equals("/reset") && method.equals("POST")) { synchronized (purchases) { purchases.clear(); } response(socket, 200, json("status", "reset")); return; }
            if (path.equals("/purchase") || path.equals("/v1/purchase") || path.equals("/v1/purchases")) {
                Map<String, String> params = params(query);
                if (method.equals("POST")) {
                    String text = new String(body, StandardCharsets.UTF_8);
                    if (contentType.contains("json")) { String sku = jsonString(text, "sku"); String purchased = jsonValue(text, "purchased"); if (sku != null) params.put("sku", sku); if (purchased != null) params.put("purchased", purchased); }
                    else params.putAll(params(text));
                }
                String sku = params.get("sku");
                if (sku == null || sku.isEmpty()) { response(socket, 400, json("error", "sku required")); return; }
                if (sku.length() > 128) { response(socket, 400, json("error", "sku too long")); return; }
                if (method.equals("POST")) { boolean value = params.containsKey("purchased") ? Boolean.parseBoolean(params.get("purchased")) : true; synchronized (purchases) { purchases.put(sku, value); } response(socket, 200, purchase(sku, value)); return; }
                if (method.equals("GET")) { boolean value; synchronized (purchases) { value = purchases.containsKey(sku) ? purchases.get(sku) : defaultPurchased; } response(socket, 200, purchase(sku, value)); return; }
                if (method.equals("DELETE")) { synchronized (purchases) { purchases.remove(sku); } response(socket, 200, json("status", "reset")); return; }
                response(socket, 405, json("error", "method not allowed")); return;
            }
            response(socket, 404, json("error", "not found; outbound forwarding disabled"));
        } catch (SocketTimeoutException e) { try { response(socket, 408, json("error", "timeout")); } catch (IOException ignored) {} }
        catch (IOException e) { if (running) event("Ошибка клиента: " + e.getMessage()); }
        finally { try { socket.close(); } catch (IOException ignored) {} }
    }

    private String purchase(String sku, boolean purchased) { return "{\"sku\":" + quote(sku) + ",\"purchaseState\":" + (purchased ? 1 : 0) + ",\"purchaseToken\":" + quote(purchased ? "local-" + sku : "") + ",\"mock\":true}"; }
    private String purchasesJson() { StringBuilder result = new StringBuilder("{\"mock\":true,\"purchases\":{"); synchronized (purchases) { boolean first = true; for (Map.Entry<String, Boolean> entry : purchases.entrySet()) { if (!first) result.append(','); first = false; result.append(quote(entry.getKey())).append(':').append(entry.getValue()); } } return result.append("}}").toString(); }
    private static Map<String, String> params(String raw) { Map<String, String> result = new LinkedHashMap<>(); for (String part : raw.split("&")) { int eq = part.indexOf('='); if (eq < 0) continue; try { result.put(URLDecoder.decode(part.substring(0, eq), "UTF-8"), URLDecoder.decode(part.substring(eq + 1), "UTF-8")); } catch (Exception ignored) {} } return result; }
    private static String jsonString(String text, String key) { Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").matcher(text); if (!m.find()) return null; return m.group(1).replace("\\\"", "\"").replace("\\\\", "\\").replace("\\n", "\n").replace("\\r", "\r").replace("\\t", "\t"); }
    private static String jsonValue(String text, String key) { Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(true|false)").matcher(text); return m.find() ? m.group(1) : null; }
    private static String json(String key, String value) { return "{" + quote(key) + ":" + quote(value) + "}"; }
    private static String quote(String value) { StringBuilder out = new StringBuilder("\""); for (int i = 0; i < value.length(); i++) { char c = value.charAt(i); if (c == '"' || c == '\\') out.append('\\').append(c); else if (c < 32) out.append(String.format(Locale.ROOT, "\\u%04x", (int) c)); else out.append(c); } return out.append('"').toString(); }
    private static String line(InputStream in) throws IOException { ByteArrayOutputStream out = new ByteArrayOutputStream(); int previous = -1, b; while ((b = in.read()) >= 0) { if (b == '\n') { if (previous == '\r') { byte[] data = out.toByteArray(); return new String(data, 0, Math.max(0, data.length - 1), StandardCharsets.US_ASCII); } return out.toString("US-ASCII"); } if (out.size() >= 8192) throw new IOException("request line too long"); out.write(b); previous = b; } return out.size() == 0 ? null : out.toString("US-ASCII"); }
    private static void response(Socket socket, int code, String body) throws IOException { byte[] data = body.getBytes(StandardCharsets.UTF_8); String status = code == 200 ? "OK" : code == 400 ? "Bad Request" : code == 404 ? "Not Found" : code == 405 ? "Method Not Allowed" : code == 408 ? "Request Timeout" : code == 413 ? "Payload Too Large" : code == 431 ? "Request Header Fields Too Large" : "Not Implemented"; String headers = "HTTP/1.1 " + code + " " + status + "\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: " + data.length + "\r\nCache-Control: no-store\r\nConnection: close\r\nServer: LuckyPather-Local/1\r\n\r\n"; OutputStream out = socket.getOutputStream(); out.write(headers.getBytes(StandardCharsets.US_ASCII)); out.write(data); out.flush(); }
    private void event(String message) { if (listener != null) { try { listener.event(message); } catch (Exception ignored) {} } }
}

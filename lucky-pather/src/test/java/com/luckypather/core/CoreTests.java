package com.luckypather.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.Signature;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.Adler32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** Dependency-free host tests; also invoked from JUnit by CoreJUnitTest. */
public final class CoreTests {
    private static int checks;
    public static void main(String[] args) throws Exception { run(); System.out.println("Lucky Pather: " + checks + " checks passed"); }
    public static void run() throws Exception { checks = 0; dex(); manifest(); apk(); proxy(); }

    private static void dex() throws Exception {
        byte[] raw = fixtureDex("Lcom/example/License;", new String[] {"isPurchased", "verifySignature", "purchaseState", "noop", "isSignatureValid"}, new String[] {"Z", "V", "I", "V", "Z"}, new boolean[] {false, true, false, false, false});
        DexFile dex = new DexFile("classes.dex", raw); check(dex.methods().size() == 5, "DEX methods");
        DexFile.Method bool = method(dex, "isPurchased"), integer = method(dex, "purchaseState"), voidMethod = method(dex, "verifySignature"), signature = method(dex, "isSignatureValid");
        check(bool.patchable() && integer.patchable() && voidMethod.patchable(), "DEX patchable methods");
        check(voidMethod.parameters.equals("Ljava/lang/String;"), "DEX parameter descriptor");
        byte[] patched = dex.patch(Arrays.asList(new DexFile.Patch(bool, 1), new DexFile.Patch(integer, 1), new DexFile.Patch(voidMethod, 0), new DexFile.Patch(signature, 0)));
        check(DexFile.u16(patched, bool.codeOffset + 16) == 0x1012, "boolean true const");
        check(DexFile.u16(patched, bool.codeOffset + 18) == 0x000f, "boolean return");
        check(DexFile.u16(patched, signature.codeOffset + 16) == 0x0012, "boolean false const");
        check(DexFile.u16(patched, voidMethod.codeOffset + 16) == 0x000e, "void return");
        check(DexFile.u16(patched, integer.codeOffset + 16) == 0x1012, "integer const");
        check(DexFile.u16(patched, integer.codeOffset + 6) == 0, "exception ranges cleared");
        check(DexFile.i32(patched, integer.codeOffset + 8) == 0, "debug info cleared");
        check(Arrays.equals(Arrays.copyOfRange(patched, 12, 32), sha1(Arrays.copyOfRange(patched, 32, patched.length))), "DEX SHA1");
        Adler32 adler = new Adler32(); adler.update(patched, 12, patched.length - 12); check(DexFile.i32(patched, 8) == (int) adler.getValue(), "DEX Adler32");
        check(!Arrays.equals(raw, patched), "DEX input untouched");
        try { dex.patch(Arrays.asList(new DexFile.Patch(bool, 2))); throw new AssertionError("boolean range should fail"); } catch (IOException expected) { check(true, "boolean range rejected"); }
        try { new DexFile("bad.dex", new byte[112]); throw new AssertionError("invalid DEX should fail"); } catch (IOException expected) { check(true, "invalid DEX rejected"); }
    }

    private static void manifest() throws Exception {
        byte[] data = fixtureManifest(); BinaryManifest manifest = BinaryManifest.parse(data);
        check(manifest.packageName.equals("com.example.license"), "binary manifest package");
        check(manifest.versionName.equals("1.0"), "binary manifest version");
        check(manifest.versionCode == 7 && manifest.minSdk == 28 && manifest.targetSdk == 35, "binary manifest SDK/version code");
        check(BinaryManifest.parse("<manifest package=\"com.example.test\" android:versionCode=\"3\"></manifest>".getBytes(StandardCharsets.UTF_8)).versionCode == 3, "plain manifest fallback");
    }

    private static void apk() throws Exception {
        File dir = Files.createTempDirectory("lucky-pather-tests-").toFile();
        try {
            File input = new File(dir, "input.apk"), output = new File(dir, "output.apk"), keys = new File(dir, "keys");
            Map<String, byte[]> entries = new LinkedHashMap<>();
            entries.put("AndroidManifest.xml", fixtureManifest());
            entries.put("classes.dex", fixtureDex("Lcom/example/License;", new String[] {"isPurchased", "verifySignature", "purchaseState", "noop", "isSignatureValid"}, new String[] {"Z", "V", "I", "V", "Z"}, new boolean[] {false, true, false, false, false}));
            entries.put("classes2.dex", fixtureDex("Lcom/example/Feature;", new String[] {"isPremium"}, new String[] {"Z"}, new boolean[] {false}));
            entries.put("resources.arsc", new byte[100]); entries.put("lib/arm64-v8a/libdemo.so", new byte[64]); entries.put("assets/hello.txt", "hello".getBytes(StandardCharsets.UTF_8)); entries.put("META-INF/CERT.RSA", "old signature".getBytes(StandardCharsets.UTF_8)); entries.put("META-INF/services/example.Service", "kept".getBytes(StandardCharsets.UTF_8));
            writeZip(input, entries); byte[] original = Files.readAllBytes(input.toPath());
            ApkTool.Inspection info = ApkTool.inspect(input); check(info.manifest.packageName.equals("com.example.license"), "APK package"); check(info.dexNames.size() == 2 && info.methods.size() == 6, "APK multi-dex");
            DexFile.Method purchase = ApkTool.select(info, "com.example.License#isPurchased", null); DexFile.Method premium = ApkTool.select(info, "classes2.dex:com.example.Feature#isPremium()Z", null); DexFile.Method verify = ApkTool.select(info, "com.example.License#verifySignature(Ljava/lang/String;)V", null);
            check(purchase.patchable() && premium.patchable() && verify.patchable(), "APK selectors");
            List<PatchSuggestions.Suggestion> suggestions = PatchSuggestions.suggest(info); check(suggestions.size() == 5, "automatic local suggestions");
            check(PatchSuggestions.suggest(purchase, "com.other.app") == null, "suggestions exclude unrelated packages");
            check(PatchSuggestions.suggest(purchase, "com.example.license").value == 1, "purchase suggestion true");
            check(PatchSuggestions.suggest(verify, "com.example.license").value == 0, "signature void suggestion");
            ApkTool.patch(input, output, keys, Arrays.asList(new DexFile.Patch(purchase, 1), new DexFile.Patch(premium, 1), new DexFile.Patch(verify, 0)));
            check(Arrays.equals(original, Files.readAllBytes(input.toPath())), "original APK unchanged");
            try (ZipFile zip = new ZipFile(output)) {
                check(zip.getEntry("META-INF/CERT.RSA") == null, "old signature stripped"); check(zip.getEntry("META-INF/services/example.Service") != null, "META-INF services preserved");
                check(new DexFile("classes.dex", read(zip, "classes.dex")).methods().size() == 5, "patched DEX readable");
                byte[] d = read(zip, "classes.dex"); DexFile dex = new DexFile("classes.dex", d); check(DexFile.u16(d, method(dex, "isPurchased").codeOffset + 16) == 0x1012, "APK boolean patch");
                byte[] d2 = read(zip, "classes2.dex"); DexFile dex2 = new DexFile("classes2.dex", d2); check(DexFile.u16(d2, method(dex2, "isPremium").codeOffset + 16) == 0x1012, "APK second DEX patch");
            }
            ApkSigner.KeyMaterial key = ApkSigner.KeyMaterial.loadOrCreate(keys); ApkSigner.KeyMaterial again = ApkSigner.KeyMaterial.loadOrCreate(keys); check(Arrays.equals(key.certificate, again.certificate), "persistent signing key"); check(key.fingerprint().length() == 95, "certificate fingerprint");
            check(aligned(output, "resources.arsc", 4), "resource alignment"); check(aligned(output, "lib/arm64-v8a/libdemo.so", 16384), "native library alignment");
            verifyV2(output, key);
            File resigned = new File(dir, "resigned.apk"); ApkTool.patch(input, resigned, keys, Collections.<DexFile.Patch>emptyList()); verifyV2(resigned, key);
            try { ApkTool.patch(input, input, keys, Collections.<DexFile.Patch>emptyList()); throw new AssertionError("same input/output should fail"); } catch (IOException expected) { check(true, "same input/output rejected"); }
        } finally { delete(dir); }
    }

    private static void proxy() throws Exception {
        LocalProxy proxy = new LocalProxy(0, true, null); proxy.start(); int port = proxy.port();
        try {
            check(port > 0 && proxy.running(), "proxy starts on loopback");
            check(request(port, "GET", "/health", null).contains("\"status\":\"ok\""), "proxy health");
            check(request(port, "GET", "/purchase?sku=demo", null).contains("\"purchaseState\":1"), "proxy default purchase");
            check(request(port, "POST", "/purchase", "{\"sku\":\"demo\",\"purchased\":false}").contains("\"purchaseState\":0"), "proxy purchase override");
            check(request(port, "GET", "/purchase?sku=demo", null).contains("\"purchaseState\":0"), "proxy purchase state persisted");
            check(request(port, "DELETE", "/purchase?sku=demo", null).contains("reset"), "proxy reset SKU");
            check(request(port, "GET", "/purchase?sku=demo", null).contains("\"purchaseState\":1"), "proxy default restored");
            check(request(port, "GET", "/missing", null).contains("not found"), "proxy no forwarding");
            try (Socket socket = new Socket("127.0.0.1", port)) { socket.getOutputStream().write("CONNECT example.test:443 HTTP/1.1\r\nHost: example.test:443\r\n\r\n".getBytes(StandardCharsets.US_ASCII)); socket.getOutputStream().flush(); byte[] data = new byte[128]; int n = socket.getInputStream().read(data); check(new String(data, 0, n, StandardCharsets.US_ASCII).contains("501"), "proxy rejects CONNECT"); }
        } finally { proxy.close(); }
        check(!proxy.running(), "proxy stops");
    }

    private static String request(int port, String method, String path, String body) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL("http://127.0.0.1:" + port + path).openConnection(); connection.setRequestMethod(method); connection.setConnectTimeout(3000); connection.setReadTimeout(3000);
        if (body != null) { connection.setDoOutput(true); connection.setRequestProperty("Content-Type", "application/json"); byte[] data = body.getBytes(StandardCharsets.UTF_8); connection.getOutputStream().write(data); }
        try { InputStream in = connection.getResponseCode() >= 400 ? connection.getErrorStream() : connection.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream(); if (in != null) { byte[] b = new byte[1024]; int n; while ((n = in.read(b)) >= 0) out.write(b, 0, n); } return out.toString("UTF-8"); } finally { connection.disconnect(); }
    }

    private static DexFile.Method method(DexFile dex, String name) { for (DexFile.Method m : dex.methods()) if (m.name.equals(name)) return m; throw new AssertionError("missing method " + name); }
    private static byte[] sha1(byte[] data) throws Exception { return MessageDigest.getInstance("SHA-1").digest(data); }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); checks++; }

    private static void verifyV2(File file, ApkSigner.KeyMaterial key) throws Exception {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long end = in.length(); in.seek(end - 22); byte[] eocd = new byte[22]; in.readFully(eocd); int cd = le(eocd, 16), cdSize = le(eocd, 12); int eocdOffset = (int) end - 22;
            check(cd + cdSize == eocdOffset, "v2 central directory offset"); in.seek(cd - 16); byte[] magic = new byte[16]; in.readFully(magic); check(new String(magic, StandardCharsets.US_ASCII).equals("APK Sig Block 42"), "v2 magic");
            in.seek(cd - 24); long size = Long.reverseBytes(in.readLong()); int start = (int) (cd - size - 8); in.seek(start); check(Long.reverseBytes(in.readLong()) == size, "v2 size fields");
            long pairSize = Long.reverseBytes(in.readLong()); int id = Integer.reverseBytes(in.readInt()); check(id == 0x7109871a && pairSize == size - 32, "v2 pair");
            byte[] value = new byte[(int) pairSize - 4]; in.readFully(value); int pos = 0; int sequenceLength = le(value, pos); pos += 4; check(sequenceLength == value.length - 4, "v2 sequence"); int signerLength = le(value, pos); pos += 4; int signerEnd = pos + signerLength; int signedLength = le(value, pos); pos += 4; byte[] signed = Arrays.copyOfRange(value, pos, pos + signedLength); pos += signedLength; int signaturesLength = le(value, pos); pos += 4; int signaturesEnd = pos + signaturesLength; int recordLength = le(value, pos); pos += 4; int algorithm = le(value, pos); pos += 4; int signatureLength = le(value, pos); pos += 4; byte[] signature = Arrays.copyOfRange(value, pos, pos + signatureLength); pos += signatureLength; check(pos == signaturesEnd && algorithm == 0x0103 && recordLength == 8 + signatureLength, "v2 signature record"); int publicLength = le(value, pos); pos += 4; byte[] publicKey = Arrays.copyOfRange(value, pos, pos + publicLength); pos += publicLength; check(pos == signerEnd && Arrays.equals(publicKey, key.publicKey.getEncoded()), "v2 public key");
            Signature rsa = Signature.getInstance("SHA256withRSA"); rsa.initVerify(key.publicKey); rsa.update(signed); check(rsa.verify(signature), "v2 RSA signature");
            int p = 0; int digestsLength = le(signed, p); p += 4; int digestRecordLength = le(signed, p); p += 4; int digestAlgorithm = le(signed, p); p += 4; int digestLength = le(signed, p); p += 4; byte[] digest = Arrays.copyOfRange(signed, p, p + digestLength); check(digestAlgorithm == 0x0103 && digestLength == 32 && digestRecordLength == 40 && digestsLength == 44, "v2 digest record");
            byte[] actual = independentDigest(in, start, cd, eocdOffset, end); check(Arrays.equals(digest, actual), "v2 content digest");
        }
    }

    private static byte[] independentDigest(RandomAccessFile in, int start, int cd, int eocd, long end) throws Exception {
        ByteArrayOutputStream digests = new ByteArrayOutputStream(); int count = 0; int[][] ranges = {{0, start}, {cd, eocd}, {eocd, (int) end}};
        for (int r = 0; r < ranges.length; r++) {
            int pos = ranges[r][0], stop = ranges[r][1]; while (pos < stop) { int n = Math.min(1024 * 1024, stop - pos); byte[] chunk = new byte[n]; in.seek(pos); in.readFully(chunk); if (r == 2) { byte[] offset = le32(start); System.arraycopy(offset, 0, chunk, 16, 4); } MessageDigest sha = MessageDigest.getInstance("SHA-256"); sha.update((byte) 0xa5); sha.update(le32(n)); sha.update(chunk); digests.write(sha.digest()); count++; pos += n; }
        }
        MessageDigest top = MessageDigest.getInstance("SHA-256"); top.update((byte) 0x5a); top.update(le32(count)); top.update(digests.toByteArray()); return top.digest();
    }

    private static boolean aligned(File file, String name, int alignment) throws Exception {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long end = in.length(); in.seek(end - 22); byte[] eocd = new byte[22]; in.readFully(eocd); int cd = le(eocd, 16), count = u16(eocd, 10); in.seek(cd);
            for (int i = 0; i < count; i++) { long p = in.getFilePointer(); byte[] header = new byte[46]; in.readFully(header); int n = u16(header, 28), x = u16(header, 30), c = u16(header, 32); byte[] raw = new byte[n]; in.readFully(raw); String entry = new String(raw, StandardCharsets.UTF_8); int local = le(header, 42); if (entry.equals(name)) { in.seek(local); byte[] h = new byte[30]; in.readFully(h); int localName = u16(h, 26), extra = u16(h, 28); return (local + 30 + localName + extra) % alignment == 0; } in.seek(p + 46 + n + x + c); }
        }
        return false;
    }

    private static void writeZip(File file, Map<String, byte[]> entries) throws IOException { try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(file))) { for (Map.Entry<String, byte[]> entry : entries.entrySet()) { out.putNextEntry(new ZipEntry(entry.getKey())); out.write(entry.getValue()); out.closeEntry(); } } }
    private static byte[] read(ZipFile zip, String name) throws IOException { try (InputStream in = zip.getInputStream(zip.getEntry(name))) { ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] b = new byte[4096]; int n; while ((n = in.read(b)) >= 0) out.write(b, 0, n); return out.toByteArray(); } }
    private static void delete(File file) { if (file.isDirectory()) for (File child : file.listFiles()) delete(child); file.delete(); }

    private static byte[] fixtureDex(String className, String[] names, String[] returns, boolean[] parameters) throws Exception {
        List<String> strings = new ArrayList<>(); strings.add(className); strings.add("Ljava/lang/Object;"); strings.add("Ljava/lang/String;"); strings.add("V"); strings.add("Z"); strings.add("I"); strings.add("VL"); for (String name : names) strings.add(name); Collections.sort(strings);
        Map<String, Integer> si = new HashMap<>(); for (int i = 0; i < strings.size(); i++) si.put(strings.get(i), i);
        List<String> types = new ArrayList<>(Arrays.asList(className, "Ljava/lang/Object;", "Ljava/lang/String;", "V", "Z", "I")); Collections.sort(types, new Comparator<String>() { public int compare(String a, String b) { return Integer.compare(si.get(a), si.get(b)); } }); Map<String, Integer> ti = new HashMap<>(); for (int i = 0; i < types.size(); i++) ti.put(types.get(i), i);
        List<String> protos = new ArrayList<>(); for (int i = 0; i < names.length; i++) { String p = returns[i] + (parameters[i] ? "Ljava/lang/String;" : ""); if (!protos.contains(p)) protos.add(p); } final Map<String, Integer> typeIndex = ti; Collections.sort(protos, new Comparator<String>() { public int compare(String a, String b) { int x = typeIndex.get(a.substring(0, 1)), y = typeIndex.get(b.substring(0, 1)); return x == y ? a.compareTo(b) : Integer.compare(x, y); } }); Map<String, Integer> pi = new HashMap<>(); for (int i = 0; i < protos.size(); i++) pi.put(protos.get(i), i);
        List<Integer> order = new ArrayList<>(); for (int i = 0; i < names.length; i++) order.add(i); final Map<String, Integer> stringIndex = si; final Map<String, Integer> protoIndex = pi; Collections.sort(order, new Comparator<Integer>() { public int compare(Integer a, Integer b) { int x = stringIndex.get(names[a]), y = stringIndex.get(names[b]); if (x != y) return Integer.compare(x, y); return Integer.compare(protoIndex.get(returns[a] + (parameters[a] ? "Ljava/lang/String;" : "")), protoIndex.get(returns[b] + (parameters[b] ? "Ljava/lang/String;" : ""))); } });
        int stringOff = 112, typeOff = stringOff + strings.size() * 4, protoOff = typeOff + types.size() * 4, methodOff = protoOff + protos.size() * 12, classOff = methodOff + names.length * 8, dataOff = classOff + 32;
        ByteArrayOutputStream out = new ByteArrayOutputStream(); out.write(new byte[dataOff]); int[] stringOffsets = new int[strings.size()];
        for (int i = 0; i < strings.size(); i++) { stringOffsets[i] = out.size(); byte[] bytes = strings.get(i).getBytes(StandardCharsets.UTF_8); out.write(uleb(strings.get(i).length())); out.write(bytes); out.write(0); }
        int typeList = align(out, 4); out.write(le32(1)); out.write(le16(ti.get("Ljava/lang/String;"))); align(out, 4);
        int classData = out.size(); out.write(uleb(0)); out.write(uleb(0)); out.write(uleb(names.length)); out.write(uleb(0)); int previous = 0;
        for (int idx : order) { int methodId = order.indexOf(idx); out.write(uleb(methodId - previous)); previous = methodId; out.write(uleb(0x9)); out.write(uleb(128)); }
        int reservedClassLength = out.size() - classData;
        int[] actualCode = new int[names.length]; for (int idx : order) { align(out, 4); actualCode[idx] = out.size(); boolean tries = names[idx].equals("purchaseState"); int size = tries ? 3 : 2; out.write(le16(parameters[idx] ? 2 : 1)); out.write(le16(parameters[idx] ? 1 : 0)); out.write(le16(0)); out.write(le16(tries ? 1 : 0)); out.write(le32(0)); out.write(le32(size)); if (returns[idx].equals("V")) { out.write(le16(0x000e)); out.write(le16(0)); } else { out.write(le16(0x0012)); out.write(le16(0x000f)); } if (tries) out.write(le16(0)); if (tries) { out.write(le16(0)); out.write(le32(0)); out.write(le16(1)); out.write(le16(1)); out.write(uleb(1)); out.write(uleb(0)); out.write(uleb(2)); } }
        int map = align(out, 4); byte[] data = out.toByteArray();
        byte[] classBytes = classData(names.length, order, actualCode); if (classBytes.length != reservedClassLength) throw new AssertionError("fixture class data width differs: " + classBytes.length + " vs " + reservedClassLength);
        System.arraycopy(classBytes, 0, data, classData, classBytes.length);
        ByteArrayOutputStream maps = new ByteArrayOutputStream(); maps.write(le32(10)); map(maps, 0, 1, 0); map(maps, 1, strings.size(), stringOff); map(maps, 2, types.size(), typeOff); map(maps, 3, protos.size(), protoOff); map(maps, 5, names.length, methodOff); map(maps, 6, 1, classOff); map(maps, 0x2002, strings.size(), stringOffsets[0]); map(maps, 0x1001, 1, typeList); map(maps, 0x2000, 1, classData); map(maps, 0x2001, names.length, actualCode[order.get(0)]); maps.write(new byte[0]);
        // Include MAP_LIST itself (11 entries) and write it after the data.
        byte[] mapData = maps.toByteArray(); put32(mapData, 0, 11); ByteArrayOutputStream mapOut = new ByteArrayOutputStream(); mapOut.write(mapData); map(mapOut, 0x1000, 1, map); data = Arrays.copyOf(data, map + mapOut.size()); System.arraycopy(mapOut.toByteArray(), 0, data, map, mapOut.size());
        System.arraycopy("dex\n035\0".getBytes(StandardCharsets.US_ASCII), 0, data, 0, 8); put32(data, 32, data.length); put32(data, 36, 112); put32(data, 40, 0x12345678); put32(data, 52, map); put32(data, 56, strings.size()); put32(data, 60, stringOff); put32(data, 64, types.size()); put32(data, 68, typeOff); put32(data, 72, protos.size()); put32(data, 76, protoOff); put32(data, 88, names.length); put32(data, 92, methodOff); put32(data, 96, 1); put32(data, 100, classOff); put32(data, 104, data.length - dataOff); put32(data, 108, dataOff);
        for (int i = 0; i < strings.size(); i++) put32(data, stringOff + i * 4, stringOffsets[i]); for (int i = 0; i < types.size(); i++) put32(data, typeOff + i * 4, si.get(types.get(i))); for (int i = 0; i < protos.size(); i++) { String p = protos.get(i); put32(data, protoOff + i * 12, si.get(p.length() > 1 ? "VL" : p.substring(0, 1))); put32(data, protoOff + i * 12 + 4, ti.get(p.substring(0, 1))); put32(data, protoOff + i * 12 + 8, p.length() > 1 ? typeList : 0); }
        for (int i = 0; i < order.size(); i++) { int idx = order.get(i); put16(data, methodOff + i * 8, ti.get(className)); put16(data, methodOff + i * 8 + 2, pi.get(returns[idx] + (parameters[idx] ? "Ljava/lang/String;" : ""))); put32(data, methodOff + i * 8 + 4, si.get(names[idx])); }
        put32(data, classOff, ti.get(className)); put32(data, classOff + 4, 1); put32(data, classOff + 8, ti.get("Ljava/lang/Object;")); put32(data, classOff + 12, 0); put32(data, classOff + 16, -1); put32(data, classOff + 20, 0); put32(data, classOff + 24, classData); put32(data, classOff + 28, 0);
        byte[] signature = sha1(Arrays.copyOfRange(data, 32, data.length)); System.arraycopy(signature, 0, data, 12, 20); Adler32 adler = new Adler32(); adler.update(data, 12, data.length - 12); put32(data, 8, (int) adler.getValue()); return data;
    }

    private static byte[] classData(int count, List<Integer> order, int[] codeOffsets) throws IOException { ByteArrayOutputStream out = new ByteArrayOutputStream(); out.write(uleb(0)); out.write(uleb(0)); out.write(uleb(count)); out.write(uleb(0)); int previous = 0; for (int idx : order) { int methodId = order.indexOf(idx); out.write(uleb(methodId - previous)); previous = methodId; out.write(uleb(0x9)); out.write(uleb(codeOffsets[idx])); } return out.toByteArray(); }
    private static int align(ByteArrayOutputStream out, int alignment) { while (out.size() % alignment != 0) out.write(0); return out.size(); }
    private static void map(ByteArrayOutputStream out, int type, int size, int offset) throws IOException { out.write(le16(type)); out.write(le16(0)); out.write(le32(size)); out.write(le32(offset)); }

    private static byte[] fixtureManifest() throws Exception {
        String[] strings = {"manifest", "package", "com.example.license", "versionName", "1.0", "versionCode", "uses-sdk", "minSdkVersion", "targetSdkVersion", "android", "http://schemas.android.com/apk/res/android"};
        ByteArrayOutputStream pool = new ByteArrayOutputStream(); int start = 28 + strings.length * 4; pool.write(new byte[start]); int[] offsets = new int[strings.length]; for (int i = 0; i < strings.length; i++) { offsets[i] = pool.size() - start; byte[] b = strings[i].getBytes(StandardCharsets.UTF_8); pool.write(b.length); pool.write(b.length); pool.write(b); pool.write(0); } align(pool, 4); byte[] poolData = pool.toByteArray(); put16(poolData, 0, 1); put16(poolData, 2, 28); put32(poolData, 4, poolData.length); put32(poolData, 8, strings.length); put32(poolData, 12, 0); put32(poolData, 16, 0x100); put32(poolData, 20, start); put32(poolData, 24, 0); for (int i = 0; i < strings.length; i++) put32(poolData, 28 + i * 4, offsets[i]);
        ByteArrayOutputStream out = new ByteArrayOutputStream(); out.write(new byte[8]); out.write(poolData); out.write(namespace(0x0100, 9, 10)); out.write(startElement(0, new int[][] {{-1, 1, 2, 3, 2}, {10, 3, 4, 3, 4}, {10, 5, -1, 0x10, 7}})); out.write(startElement(6, new int[][] {{10, 7, -1, 0x10, 28}, {10, 8, -1, 0x10, 35}})); out.write(endElement(6)); out.write(endElement(0)); out.write(namespace(0x0101, 9, 10)); byte[] data = out.toByteArray(); put16(data, 0, 3); put16(data, 2, 8); put32(data, 4, data.length); return data;
    }
    private static byte[] namespace(int type, int prefix, int uri) throws IOException { ByteArrayOutputStream out = new ByteArrayOutputStream(); out.write(le16(type)); out.write(le16(16)); out.write(le32(24)); out.write(le32(1)); out.write(le32(-1)); out.write(le32(prefix)); out.write(le32(uri)); return out.toByteArray(); }
    private static byte[] startElement(int name, int[][] attrs) throws IOException { ByteArrayOutputStream out = new ByteArrayOutputStream(); out.write(le16(0x0102)); out.write(le16(16)); out.write(le32(36 + attrs.length * 20)); out.write(le32(1)); out.write(le32(-1)); out.write(le32(-1)); out.write(le32(name)); out.write(le16(20)); out.write(le16(20)); out.write(le16(attrs.length)); out.write(le16(0)); out.write(le16(0)); out.write(le16(0)); for (int[] a : attrs) { out.write(le32(a[0])); out.write(le32(a[1])); out.write(le32(a[2])); out.write(le16(8)); out.write(0); out.write(a[3]); out.write(le32(a[4])); } return out.toByteArray(); }
    private static byte[] endElement(int name) throws IOException { ByteArrayOutputStream out = new ByteArrayOutputStream(); out.write(le16(0x0103)); out.write(le16(16)); out.write(le32(24)); out.write(le32(1)); out.write(le32(-1)); out.write(le32(-1)); out.write(le32(name)); return out.toByteArray(); }

    private static byte[] uleb(int value) { ByteArrayOutputStream out = new ByteArrayOutputStream(); do { int b = value & 0x7f; value >>>= 7; if (value != 0) b |= 0x80; out.write(b); } while (value != 0); return out.toByteArray(); }
    private static byte[] le16(int value) { return new byte[] {(byte) value, (byte) (value >>> 8)}; }
    private static byte[] le32(int value) { return new byte[] {(byte) value, (byte) (value >>> 8), (byte) (value >>> 16), (byte) (value >>> 24)}; }
    private static void put16(byte[] data, int offset, int value) { data[offset] = (byte) value; data[offset + 1] = (byte) (value >>> 8); }
    private static void put32(byte[] data, int offset, int value) { data[offset] = (byte) value; data[offset + 1] = (byte) (value >>> 8); data[offset + 2] = (byte) (value >>> 16); data[offset + 3] = (byte) (value >>> 24); }
    private static int u16(byte[] data, int offset) { return (data[offset] & 255) | ((data[offset + 1] & 255) << 8); }
    private static int le(byte[] data, int offset) { return (data[offset] & 255) | ((data[offset + 1] & 255) << 8) | ((data[offset + 2] & 255) << 16) | ((data[offset + 3] & 255) << 24); }
}

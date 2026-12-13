package com.luckypather.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** Inspects and repackages a standalone APK without modifying the original. */
public final class ApkTool {
    private ApkTool() {}

    public static final class Inspection {
        public final BinaryManifest manifest;
        public final List<DexFile.Method> methods;
        public final List<String> dexNames;
        Inspection(BinaryManifest manifest, List<DexFile.Method> methods, List<String> dexNames) { this.manifest = manifest; this.methods = methods; this.dexNames = dexNames; }
    }

    public static Inspection inspect(File apk) throws IOException {
        try (ZipFile zip = new ZipFile(apk)) {
            ZipEntry manifest = zip.getEntry("AndroidManifest.xml");
            if (manifest == null) throw new IOException("В файле нет AndroidManifest.xml — это не APK");
            if (manifest.getSize() > 16 * 1024 * 1024) throw new IOException("AndroidManifest.xml слишком большой");
            BinaryManifest info = BinaryManifest.parse(read(zip, manifest));
            if (info.split != null && !info.split.isEmpty()) throw new IOException("Это split APK. Нужен самостоятельный base APK, а не split/config APK");
            List<String> names = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) { ZipEntry entry = entries.nextElement(); if (!seen.add(entry.getName())) throw new IOException("Повторяющееся имя ZIP: " + entry.getName()); if (isDex(entry.getName())) names.add(entry.getName()); }
            Collections.sort(names, new Comparator<String>() { public int compare(String a, String b) { int x = dexNumber(a), y = dexNumber(b); return x == y ? a.compareTo(b) : Integer.compare(x, y); } });
            List<DexFile.Method> methods = new ArrayList<>();
            for (String name : names) {
                ZipEntry entry = zip.getEntry(name);
                if (entry.getSize() > DexFile.MAX_DEX_SIZE) throw new IOException("DEX больше 64 МБ: " + name);
                methods.addAll(new DexFile(name, read(zip, entry)).methods());
            }
            return new Inspection(info, methods, names);
        }
    }

    public static void patch(File input, File output, File keyDirectory, List<DexFile.Patch> patches) throws IOException {
        if (input.getCanonicalFile().equals(output.getCanonicalFile())) throw new IOException("Выходной APK не должен совпадать с исходным");
        Inspection inspection = inspect(input);
        if (patches.isEmpty() && inspection.dexNames.isEmpty()) throw new IOException("В APK нет classes.dex");
        Map<String, List<DexFile.Patch>> grouped = new LinkedHashMap<>();
        Set<String> keys = new HashSet<>();
        for (DexFile.Patch patch : patches) {
            if (!inspection.dexNames.contains(patch.dex)) throw new IOException("DEX не найден: " + patch.dex);
            if (!keys.add(patch.key())) throw new IOException("Повторное правило: " + patch.key());
            boolean exists = false;
            for (DexFile.Method m : inspection.methods) if (m.key().equals(patch.key())) { String error = m.problem(patch.value); if (error != null) throw new IOException(m.label() + ": " + error); exists = true; break; }
            if (!exists) throw new IOException("Метод не найден: " + patch.key());
            if (!grouped.containsKey(patch.dex)) grouped.put(patch.dex, new ArrayList<DexFile.Patch>());
            grouped.get(patch.dex).add(patch);
        }
        File parent = output.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("Не удалось создать каталог вывода");
        File unsigned = File.createTempFile("lucky-unsigned-", ".apk", parent);
        File signed = File.createTempFile("lucky-signed-", ".apk", parent);
        try {
            repackage(input, unsigned, grouped);
            ApkSigner.KeyMaterial key = ApkSigner.KeyMaterial.loadOrCreate(keyDirectory);
            ApkSigner.sign(unsigned, signed, key);
            if (output.exists() && !output.delete()) throw new IOException("Не удалось заменить выходной файл");
            if (!signed.renameTo(output)) { copyFile(signed, output); if (!signed.delete()) throw new IOException("Не удалось удалить временный файл"); }
        } finally { unsigned.delete(); signed.delete(); }
    }

    public static List<DexFile.Method> search(Inspection inspection, String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<DexFile.Method> result = new ArrayList<>();
        for (DexFile.Method m : inspection.methods) {
            if (q.equals("*") || q.isEmpty() || m.label().toLowerCase(Locale.ROOT).contains(q)) result.add(m);
        }
        Collections.sort(result, new Comparator<DexFile.Method>() { public int compare(DexFile.Method a, DexFile.Method b) { int score = Integer.compare(b.score(), a.score()); return score == 0 ? a.label().compareTo(b.label()) : score; } });
        return result;
    }

    public static DexFile.Method select(Inspection inspection, String selector, String dex) throws IOException {
        String classPart = selector, methodPart = null, parameters = null, returnType = null;
        if (selector.contains(":")) { int colon = selector.indexOf(':'); if (selector.substring(0, colon).matches("classes[0-9]*\\.dex")) { if (dex != null && !dex.equals(selector.substring(0, colon))) throw new IOException("Противоречивые DEX в аргументах"); dex = selector.substring(0, colon); classPart = selector.substring(colon + 1); } }
        int hash = classPart.indexOf('#');
        if (hash > 0) { methodPart = classPart.substring(hash + 1); classPart = classPart.substring(0, hash); }
        if (methodPart != null) {
            int open = methodPart.indexOf('('), close = methodPart.indexOf(')');
            if (open >= 0 && close > open) { parameters = methodPart.substring(open + 1, close); if (close + 1 < methodPart.length()) returnType = methodPart.substring(close + 1); methodPart = methodPart.substring(0, open); }
        }
        if (methodPart == null || methodPart.isEmpty()) throw new IOException("Селектор метода: класс#метод или classes.dex:класс#метод(параметры)тип");
        String classDescriptor = DexFile.normalizeClass(classPart);
        List<DexFile.Method> found = new ArrayList<>();
        for (DexFile.Method method : inspection.methods) if ((dex == null || dex.equals(method.dex)) && method.classDescriptor.equals(classDescriptor) && method.name.equals(methodPart) && (parameters == null || parameters.equals(method.parameters)) && (returnType == null || returnType.equals(method.returnType))) found.add(method);
        if (found.isEmpty()) throw new IOException("Метод не найден: " + selector);
        if (found.size() != 1) throw new IOException("Метод неоднозначен: " + selector + "; укажите DEX и полную сигнатуру");
        return found.get(0);
    }

    private static void repackage(File input, File output, Map<String, List<DexFile.Patch>> patches) throws IOException {
        try (ZipFile zip = new ZipFile(input); FileOutputStream raw = new FileOutputStream(output); CountingOutput count = new CountingOutput(raw); ZipOutputStream out = new ZipOutputStream(count, StandardCharsets.UTF_8)) {
            Map<String, ZipEntry> original = new LinkedHashMap<>();
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement(); String name = entry.getName();
                if (signatureEntry(name)) continue;
                if (name.startsWith("/") || name.contains("\\") || name.contains("../") || name.equals("..")) throw new IOException("Небезопасное имя ZIP: " + name);
                if (original.put(name, entry) != null) throw new IOException("Повторяющееся имя ZIP: " + name);
            }
            List<String> names = new ArrayList<>(original.keySet());
            Collections.sort(names, new Comparator<String>() { public int compare(String a, String b) { int x = order(a), y = order(b); return x == y ? a.compareTo(b) : Integer.compare(x, y); } });
            for (String name : names) {
                ZipEntry old = original.get(name); byte[] replacement = null;
                if (patches.containsKey(name)) replacement = new DexFile(name, read(zip, old)).patch(patches.get(name));
                ZipEntry entry = new ZipEntry(name);
                entry.setMethod(ZipEntry.STORED);
                if (old.getTime() > 0) entry.setTime(old.getTime()); else entry.setTime(315532800000L);
                long size = replacement == null ? old.getSize() : replacement.length;
                long crc = replacement == null ? old.getCrc() : crc(replacement);
                if (size < 0 || crc < 0) throw new IOException("Неверные размер/CRC ZIP: " + name);
                entry.setSize(size); entry.setCompressedSize(size); entry.setCrc(crc);
                byte[] extra = alignment(count.written, name, alignmentFor(name)); if (extra.length != 0) entry.setExtra(extra);
                out.putNextEntry(entry);
                if (replacement != null) out.write(replacement);
                else { CRC32 actual = new CRC32(); long copied = 0; try (InputStream in = zip.getInputStream(old)) { if (in == null) throw new IOException("ZIP-элемент не читается: " + name); byte[] buffer = new byte[64 * 1024]; int n; while ((n = in.read(buffer)) >= 0) { out.write(buffer, 0, n); actual.update(buffer, 0, n); copied += n; } } if (copied != size || actual.getValue() != crc) throw new IOException("Неверный CRC ZIP: " + name); }
                out.closeEntry();
            }
        }
    }

    private static int order(String name) { if (name.equals("AndroidManifest.xml")) return 0; if (name.equals("resources.arsc")) return 1; if (isDex(name)) return 2; return 3; }
    private static int alignmentFor(String name) { if (name.endsWith(".so") && name.startsWith("lib/")) return 16384; return 4; }
    private static byte[] alignment(long offset, String name, int alignment) {
        int nameSize = name.getBytes(StandardCharsets.UTF_8).length;
        int pad = (int) ((alignment - ((offset + 30 + nameSize) % alignment)) % alignment);
        if (pad == 0) return new byte[0];
        if (pad < 4) pad += alignment;
        byte[] data = new byte[pad]; data[0] = 0x35; data[1] = (byte) 0xd9; data[2] = (byte) ((pad - 4) & 255); data[3] = (byte) (((pad - 4) >>> 8) & 255); return data;
    }
    private static long crc(byte[] data) { CRC32 crc = new CRC32(); crc.update(data); return crc.getValue(); }
    private static boolean isDex(String name) { return name.matches("classes[0-9]*\\.dex"); }
    private static int dexNumber(String name) { if (name.equals("classes.dex")) return 1; try { return Integer.parseInt(name.substring(7, name.length() - 4)); } catch (Exception e) { return Integer.MAX_VALUE; } }
    private static boolean signatureEntry(String name) { String upper = name.toUpperCase(Locale.ROOT); if (!upper.startsWith("META-INF/")) return false; String leaf = upper.substring(9); if (leaf.contains("/")) return false; return leaf.equals("MANIFEST.MF") || leaf.endsWith(".SF") || leaf.endsWith(".RSA") || leaf.endsWith(".DSA") || leaf.endsWith(".EC") || leaf.startsWith("SIG-"); }
    private static byte[] read(ZipFile zip, ZipEntry entry) throws IOException { try (InputStream in = zip.getInputStream(entry)) { if (in == null) throw new IOException("ZIP-элемент не читается: " + entry.getName()); ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buffer = new byte[64 * 1024]; int n; while ((n = in.read(buffer)) >= 0) out.write(buffer, 0, n); return out.toByteArray(); } }
    private static void copyFile(File source, File target) throws IOException { try (InputStream in = new java.io.FileInputStream(source); OutputStream out = new FileOutputStream(target)) { byte[] buffer = new byte[64 * 1024]; int n; while ((n = in.read(buffer)) >= 0) out.write(buffer, 0, n); } }
    private static final class CountingOutput extends OutputStream { final OutputStream target; long written; CountingOutput(OutputStream target) { this.target = target; } public void write(int b) throws IOException { target.write(b); written++; } public void write(byte[] b, int off, int len) throws IOException { target.write(b, off, len); written += len; } public void flush() throws IOException { target.flush(); } public void close() throws IOException { target.close(); } }
}

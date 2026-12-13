package com.luckypather.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads only the package/version/SDK fields from Android's binary XML manifest. */
public final class BinaryManifest {
    public final String packageName, versionName, split;
    public final int versionCode, minSdk, targetSdk;
    private BinaryManifest(String packageName, String versionName, int versionCode, int minSdk, int targetSdk, String split) {
        this.packageName = packageName; this.versionName = versionName; this.versionCode = versionCode; this.minSdk = minSdk; this.targetSdk = targetSdk; this.split = split;
    }

    public static BinaryManifest parse(byte[] data) throws IOException {
        if (data.length < 8) throw new IOException("AndroidManifest.xml пустой");
        if (u16(data, 0) != 0x0003) {
            String xml = new String(data, StandardCharsets.UTF_8);
            if (!xml.contains("<manifest")) throw new IOException("AndroidManifest.xml не распознан");
            return new BinaryManifest(attr(xml, "package"), attr(xml, "versionName"), number(attr(xml, "versionCode")),
                    number(attr(xml, "minSdkVersion")), number(attr(xml, "targetSdkVersion")), attr(xml, "split"));
        }
        String[] strings = null;
        String pkg = "", version = "", split = "";
        int code = 0, min = 0, target = 0;
        int pos = u16(data, 2);
        if (pos < 8 || pos > data.length) throw new IOException("Неверный AndroidManifest.xml");
        while (pos + 8 <= data.length) {
            int type = u16(data, pos), header = u16(data, pos + 2), size = u32(data, pos + 4);
            if (size < 8 || size > data.length - pos || header < 8 || header > size) throw new IOException("Неверный блок AndroidManifest.xml");
            if (type == 0x0001) strings = strings(data, pos, header, size);
            if (type == 0x0102 && strings != null) {
                if (header < 16 || size < 36) throw new IOException("Неверный элемент AndroidManifest.xml");
                int ext = pos + header;
                String element = get(strings, u32(data, ext + 4));
                int attrStart = u16(data, ext + 8), attrSize = u16(data, ext + 10), count = u16(data, ext + 12);
                if (attrSize < 20 || attrStart < 20 || attrStart + count * attrSize > size - header) throw new IOException("Неверные атрибуты AndroidManifest.xml");
                for (int i = 0; i < count; i++) {
                    int a = ext + attrStart + i * attrSize;
                    String name = get(strings, u32(data, a + 4));
                    int raw = u32(data, a + 8), typed = u32(data, a + 16);
                    int dataType = data[a + 15] & 255;
                    String value = raw != 0xffffffff ? get(strings, raw) : dataType == 3 ? get(strings, typed) : dataType == 0x10 || dataType == 0x11 ? Integer.toString(typed) : "";
                    if ("manifest".equals(element)) {
                        if ("package".equals(name)) pkg = value;
                        if ("versionName".equals(name)) version = value;
                        if ("versionCode".equals(name)) code = number(value);
                        if ("split".equals(name)) split = value;
                    } else if ("uses-sdk".equals(element)) {
                        if ("minSdkVersion".equals(name)) min = number(value);
                        if ("targetSdkVersion".equals(name)) target = number(value);
                    }
                }
            }
            pos += size;
        }
        if (pkg == null || pkg.isEmpty()) throw new IOException("В AndroidManifest.xml нет package");
        return new BinaryManifest(pkg, version, code, min, target, split);
    }

    private static String[] strings(byte[] data, int pos, int header, int size) throws IOException {
        if (header < 28) throw new IOException("Неверный string pool AndroidManifest.xml");
        int count = u32(data, pos + 8), flags = u32(data, pos + 16), start = u32(data, pos + 20);
        if (count < 0 || count > 100000 || start < header || start > size || (long) count * 4 > size - header) throw new IOException("Неверные строки AndroidManifest.xml");
        String[] strings = new String[count];
        for (int i = 0; i < count; i++) {
            int relative = u32(data, pos + header + i * 4);
            int offset = pos + start + relative;
            if (offset < pos + start || offset >= pos + size) throw new IOException("Неверное смещение строки AndroidManifest.xml");
            if ((flags & 0x100) != 0) {
                int chars = utf8Length(data, offset, pos + size); offset += lengthBytes(data, offset);
                int bytes = utf8Length(data, offset, pos + size); offset += lengthBytes(data, offset);
                if (bytes < 0 || offset + bytes > pos + size || chars < 0) throw new IOException("Неверная UTF-8 строка AndroidManifest.xml");
                strings[i] = new String(data, offset, bytes, StandardCharsets.UTF_8);
            } else {
                int chars = utf16Length(data, offset); offset += utf16LengthBytes(data, offset);
                if (chars < 0 || offset + chars * 2 > pos + size) throw new IOException("Неверная UTF-16 строка AndroidManifest.xml");
                StringBuilder value = new StringBuilder();
                for (int j = 0; j < chars; j++) value.append((char) u16(data, offset + j * 2));
                strings[i] = value.toString();
            }
        }
        return strings;
    }

    private static int utf8Length(byte[] data, int pos, int end) throws IOException { if (pos < 0 || pos >= end) throw new IOException("Неверная UTF-8 строка AndroidManifest.xml"); int a = data[pos] & 255; if ((a & 0x80) == 0) return a; if (pos + 1 >= end) throw new IOException("Неверная UTF-8 строка AndroidManifest.xml"); return ((a & 0x7f) << 8) | (data[pos + 1] & 255); }
    private static int lengthBytes(byte[] data, int pos) { return (data[pos] & 0x80) == 0 ? 1 : 2; }
    private static int utf16Length(byte[] data, int pos) throws IOException { int a = u16(data, pos); return (a & 0x8000) == 0 ? a : ((a & 0x7fff) << 16) | u16(data, pos + 2); }
    private static int utf16LengthBytes(byte[] data, int pos) throws IOException { return (u16(data, pos) & 0x8000) == 0 ? 2 : 4; }
    private static String get(String[] strings, int index) { return index >= 0 && index < strings.length ? strings[index] : ""; }
    private static int u16(byte[] data, int offset) throws IOException { if (offset < 0 || offset + 2 > data.length) throw new IOException("Неверный AndroidManifest.xml"); return (data[offset] & 255) | ((data[offset + 1] & 255) << 8); }
    private static int u32(byte[] data, int offset) throws IOException { if (offset < 0 || offset + 4 > data.length) throw new IOException("Неверный AndroidManifest.xml"); return (data[offset] & 255) | ((data[offset + 1] & 255) << 8) | ((data[offset + 2] & 255) << 16) | ((data[offset + 3] & 255) << 24); }
    private static String attr(String xml, String name) { Matcher m = Pattern.compile("(?:android:)?" + Pattern.quote(name) + "\\s*=\\s*([\"'])(.*?)\\1").matcher(xml); return m.find() ? m.group(2) : ""; }
    private static int number(String value) { try { return value.startsWith("0x") ? Integer.parseInt(value.substring(2), 16) : Integer.parseInt(value); } catch (Exception e) { return 0; } }
}

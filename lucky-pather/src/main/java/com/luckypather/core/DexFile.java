package com.luckypather.core;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.Adler32;

/** Small DEX 035–041 reader and in-place constant-return patcher. No Android APIs. */
public final class DexFile {
    public static final int MAX_DEX_SIZE = 64 * 1024 * 1024;
    private static final int ACC_NATIVE = 0x0100;
    private static final int ACC_ABSTRACT = 0x0400;
    private final String name;
    private final byte[] data;
    private final List<Method> methods = new ArrayList<>();

    public DexFile(String name, byte[] data) throws IOException {
        this.name = name;
        if (data.length < 112 || data.length > MAX_DEX_SIZE) {
            throw new IOException("Неверный размер DEX: " + name);
        }
        if (data[0] != 'd' || data[1] != 'e' || data[2] != 'x' || data[3] != '\n' || data[7] != 0) {
            throw new IOException("Не DEX: " + name);
        }
        String version = new String(data, 4, 3, java.nio.charset.StandardCharsets.US_ASCII);
        if (!Arrays.asList("035", "037", "038", "039", "040", "041").contains(version)) {
            throw new IOException("Неподдерживаемая версия DEX: " + version);
        }
        if (i32(data, 40) != 0x12345678) throw new IOException("DEX должен быть little-endian: " + name);
        if (i32(data, 36) < 112 || i32(data, 32) != data.length) {
            throw new IOException("Неверный заголовок DEX: " + name);
        }
        this.data = data.clone();
        parse();
    }

    public String name() { return name; }
    public List<Method> methods() { return Collections.unmodifiableList(methods); }
    public byte[] bytes() { return data.clone(); }

    public byte[] patch(List<Patch> patches) throws IOException {
        byte[] result = data.clone();
        Set<String> seen = new HashSet<>();
        for (Patch patch : patches) {
            if (!name.equals(patch.dex)) continue;
            if (!seen.add(patch.key())) throw new IOException("Повторное правило: " + patch.key());
            Method target = find(patch);
            if (target == null) throw new IOException("Метод не найден: " + patch.key());
            String reason = target.problem(patch.value);
            if (reason != null) throw new IOException(target.label() + ": " + reason);
            int pos = target.codeOffset + 16;
            int written = 0;
            if ("V".equals(target.returnType)) {
                put16(result, pos, 0x000e); // return-void
                written = 1;
            } else if (patch.value >= -8 && patch.value <= 7) {
                put16(result, pos, 0x12 | ((patch.value & 15) << 12)); // const/4 v0
                put16(result, pos + 2, 0x000f); // return v0
                written = 2;
            } else if (patch.value >= -32768 && patch.value <= 32767 && target.insnsSize >= 3) {
                put16(result, pos, 0x0013); // const/16 v0
                put16(result, pos + 2, patch.value & 0xffff);
                put16(result, pos + 4, 0x000f);
                written = 3;
            } else if (target.insnsSize >= 4) {
                put16(result, pos, 0x0014); // const v0
                put16(result, pos + 2, patch.value & 0xffff);
                put16(result, pos + 4, (patch.value >>> 16) & 0xffff);
                put16(result, pos + 6, 0x000f);
                written = 4;
            } else {
                throw new IOException(target.label() + ": недостаточно инструкций для значения");
            }
            for (int n = written; n < target.insnsSize; n++) put16(result, pos + n * 2, 0);
            // Old exception ranges/debug positions are no longer meaningful after replacing the body.
            put16(result, target.codeOffset + 6, 0);
            put32(result, target.codeOffset + 8, 0);
        }
        if (seen.isEmpty()) return result;
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] signature = sha1.digest(Arrays.copyOfRange(result, 32, result.length));
            System.arraycopy(signature, 0, result, 12, 20);
            Adler32 adler = new Adler32();
            adler.update(result, 12, result.length - 12);
            put32(result, 8, (int) adler.getValue());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-1 недоступен", e);
        }
        return result;
    }

    private Method find(Patch patch) {
        for (Method m : methods) {
            if (m.classDescriptor.equals(patch.classDescriptor) && m.name.equals(patch.method)
                    && m.parameters.equals(patch.parameters) && m.returnType.equals(patch.returnType)) return m;
        }
        return null;
    }

    private void parse() throws IOException {
        int stringCount = i32(data, 56), stringOffset = i32(data, 60);
        int typeCount = i32(data, 64), typeOffset = i32(data, 68);
        int protoCount = i32(data, 72), protoOffset = i32(data, 76);
        int methodCount = i32(data, 88), methodOffset = i32(data, 92);
        int classCount = i32(data, 96), classOffset = i32(data, 100);
        checkTable(stringOffset, stringCount, 4);
        checkTable(typeOffset, typeCount, 4);
        checkTable(protoOffset, protoCount, 12);
        checkTable(methodOffset, methodCount, 8);
        checkTable(classOffset, classCount, 32);
        String[] strings = new String[stringCount];
        for (int i = 0; i < stringCount; i++) strings[i] = string(i32(data, stringOffset + i * 4));
        String[] types = new String[typeCount];
        for (int i = 0; i < typeCount; i++) types[i] = stringAt(strings, i32(data, typeOffset + i * 4));
        String[] returns = new String[protoCount];
        String[] params = new String[protoCount];
        for (int i = 0; i < protoCount; i++) {
            int offset = protoOffset + i * 12;
            returns[i] = typeAt(types, i32(data, offset + 4));
            int parametersOffset = i32(data, offset + 8);
            StringBuilder p = new StringBuilder();
            if (parametersOffset != 0) {
                int n = i32(data, parametersOffset);
                if (n > 65535) throw new IOException("Слишком много параметров в DEX");
                range(parametersOffset + 4, n * 2L);
                for (int j = 0; j < n; j++) p.append(typeAt(types, u16(data, parametersOffset + 4 + j * 2)));
            }
            params[i] = p.toString();
        }
        String[] methodClasses = new String[methodCount];
        String[] methodNames = new String[methodCount];
        String[] methodReturns = new String[methodCount];
        String[] methodParams = new String[methodCount];
        for (int i = 0; i < methodCount; i++) {
            int offset = methodOffset + i * 8;
            int proto = u16(data, offset + 2);
            if (proto >= protoCount) throw new IOException("Неверный proto_id в DEX");
            methodClasses[i] = typeAt(types, u16(data, offset));
            methodNames[i] = stringAt(strings, i32(data, offset + 4));
            methodReturns[i] = returns[proto];
            methodParams[i] = params[proto];
        }
        for (int i = 0; i < classCount; i++) {
            int definition = classOffset + i * 32;
            String classDescriptor = typeAt(types, i32(data, definition));
            int dataOffset = i32(data, definition + 24);
            if (dataOffset == 0) continue;
            Cursor c = new Cursor(data, dataOffset);
            int staticFields = c.uleb();
            int instanceFields = c.uleb();
            int direct = c.uleb();
            int virtual = c.uleb();
            if (staticFields < 0 || instanceFields < 0 || direct < 0 || virtual < 0 || staticFields > 1000000 || instanceFields > 1000000 || direct > 1000000 || virtual > 1000000) throw new IOException("Неверный class_data_item");
            for (int j = 0; j < staticFields + instanceFields; j++) { c.uleb(); c.uleb(); }
            int previous = 0;
            for (int j = 0; j < direct + virtual; j++) {
                if (j == direct) previous = 0;
                previous += c.uleb();
                int access = c.uleb();
                int code = c.uleb();
                if (previous < 0 || previous >= methodCount) throw new IOException("Неверный method_idx в DEX");
                if (!classDescriptor.equals(methodClasses[previous])) continue;
                int registers = 0, ins = 0, size = 0;
                if (code != 0) {
                    range(code, 16);
                    registers = u16(data, code);
                    ins = u16(data, code + 2);
                    size = i32(data, code + 12);
                    if (size > 0x7fffffff / 2) throw new IOException("Неверный размер кода DEX");
                    range(code + 16, (long) size * 2);
                }
                methods.add(new Method(name, classDescriptor, methodNames[previous], methodParams[previous],
                        methodReturns[previous], access, code, registers, ins, size));
            }
        }
    }

    private String string(int offset) throws IOException {
        Cursor c = new Cursor(data, offset);
        int utf16Size = c.uleb();
        if (utf16Size > data.length) throw new IOException("Неверная строка DEX");
        StringBuilder result = new StringBuilder();
        while (true) {
            int b = c.byteValue();
            if (b == 0) break;
            if ((b & 0x80) == 0) result.append((char) b);
            else if ((b & 0xe0) == 0xc0) {
                int b2 = c.byteValue();
                if ((b2 & 0xc0) != 0x80) throw new IOException("Неверная MUTF-8 строка DEX");
                result.append((char) (((b & 0x1f) << 6) | (b2 & 0x3f)));
            } else if ((b & 0xf0) == 0xe0) {
                int b2 = c.byteValue(), b3 = c.byteValue();
                if ((b2 & 0xc0) != 0x80 || (b3 & 0xc0) != 0x80) throw new IOException("Неверная MUTF-8 строка DEX");
                result.append((char) (((b & 0x0f) << 12) | ((b2 & 0x3f) << 6) | (b3 & 0x3f)));
            } else throw new IOException("Неверная MUTF-8 строка DEX");
        }
        if (result.length() != utf16Size) throw new IOException("Неверный размер строки DEX");
        return result.toString();
    }

    private void checkTable(int offset, int count, int size) throws IOException {
        if (count < 0 || offset < 0 || (count != 0 && offset == 0)) throw new IOException("Неверная таблица DEX");
        range(offset, (long) count * size);
    }

    private void range(int offset, long size) throws IOException {
        if (offset < 0 || size < 0 || offset > data.length || size > data.length - offset) throw new IOException("Выход за границы DEX: " + name);
    }

    private static String stringAt(String[] values, int index) throws IOException {
        if (index < 0 || index >= values.length) throw new IOException("Неверный string_id в DEX");
        return values[index];
    }

    private static String typeAt(String[] values, int index) throws IOException {
        if (index < 0 || index >= values.length) throw new IOException("Неверный type_id в DEX");
        return values[index];
    }

    static int u16(byte[] bytes, int offset) throws IOException {
        if (offset < 0 || offset + 2 > bytes.length) throw new IOException("Выход за границы DEX");
        return (bytes[offset] & 255) | ((bytes[offset + 1] & 255) << 8);
    }

    static int i32(byte[] bytes, int offset) throws IOException {
        if (offset < 0 || offset + 4 > bytes.length) throw new IOException("Выход за границы DEX");
        return (bytes[offset] & 255) | ((bytes[offset + 1] & 255) << 8) | ((bytes[offset + 2] & 255) << 16) | ((bytes[offset + 3] & 255) << 24);
    }

    private static void put16(byte[] bytes, int offset, int value) { bytes[offset] = (byte) value; bytes[offset + 1] = (byte) (value >>> 8); }
    private static void put32(byte[] bytes, int offset, int value) {
        bytes[offset] = (byte) value; bytes[offset + 1] = (byte) (value >>> 8); bytes[offset + 2] = (byte) (value >>> 16); bytes[offset + 3] = (byte) (value >>> 24);
    }

    private static final class Cursor {
        final byte[] data; int pos;
        Cursor(byte[] data, int pos) throws IOException { this.data = data; if (pos < 0 || pos >= data.length) throw new IOException("Неверное смещение DEX"); this.pos = pos; }
        int byteValue() throws IOException { if (pos >= data.length) throw new IOException("Неполные данные DEX"); return data[pos++] & 255; }
        int uleb() throws IOException {
            int value = 0;
            for (int i = 0; i < 5; i++) {
                int b = byteValue();
                if (i == 4 && (b & 0xf0) != 0) throw new IOException("Неверный ULEB128 в DEX");
                value |= (b & 0x7f) << (i * 7);
                if ((b & 0x80) == 0) return value;
            }
            throw new IOException("Неверный ULEB128 в DEX");
        }
    }

    public static final class Method {
        public final String dex, classDescriptor, name, parameters, returnType;
        public final int access, codeOffset, registers, ins, insnsSize;
        Method(String dex, String classDescriptor, String name, String parameters, String returnType,
               int access, int codeOffset, int registers, int ins, int insnsSize) {
            this.dex = dex; this.classDescriptor = classDescriptor; this.name = name; this.parameters = parameters;
            this.returnType = returnType; this.access = access; this.codeOffset = codeOffset; this.registers = registers;
            this.ins = ins; this.insnsSize = insnsSize;
        }
        public String className() { return classDescriptor.startsWith("L") && classDescriptor.endsWith(";") ? classDescriptor.substring(1, classDescriptor.length() - 1).replace('/', '.') : classDescriptor; }
        public String label() { return className() + "#" + name + "(" + parameters + ")" + returnType; }
        public String key() { return dex + ":" + classDescriptor + "#" + name + "(" + parameters + ")" + returnType; }
        public boolean patchable() { return problem(0) == null || ("Z".equals(returnType) && problem(1) == null); }
        public String problem(int value) {
            if (codeOffset == 0 || (access & (ACC_NATIVE | ACC_ABSTRACT)) != 0) return "нет Java/DEX-кода (native или abstract)";
            if (name.equals("<init>") || name.equals("<clinit>")) return "конструкторы не патчатся";
            if (!returnType.equals("V") && !returnType.equals("Z") && !returnType.equals("I")) return "поддерживаются только void, boolean и int";
            if ("V".equals(returnType)) { if (value != 0) return "для void нужен вариант «ничего не делать»"; return insnsSize < 1 ? "слишком короткий метод" : null; }
            if (registers < 1) return "нет регистра для результата";
            if (insnsSize < 2) return "слишком короткий метод для результата";
            if ("Z".equals(returnType) && value != 0 && value != 1) return "boolean принимает только true/false";
            if (value < -8 || value > 7) {
                if (value >= -32768 && value <= 32767 && insnsSize < 3) return "недостаточно инструкций для значения";
                if ((value < -32768 || value > 32767) && insnsSize < 4) return "недостаточно инструкций для значения";
            }
            return null;
        }
        public int score() {
            String text = (className() + " " + name).toLowerCase(Locale.ROOT);
            String[] words = {"signature", "signing", "certificate", "license", "licence", "purchase", "billing", "premium", "entitlement", "unlock", "bought", "paid", "verify", "validation", "valid", "ispro"};
            int score = 0;
            for (String word : words) if (text.contains(word)) score += word.length() > 6 ? 3 : 2;
            if (text.contains("android.") || text.contains("androidx.") || text.contains("kotlin.") || text.contains("com.google.")) score -= 10;
            return score;
        }
    }

    public static final class Patch {
        public final String dex, classDescriptor, method, parameters, returnType;
        public final int value;
        public Patch(Method method, int value) { this(method.dex, method.classDescriptor, method.name, method.parameters, method.returnType, value); }
        public Patch(String dex, String classDescriptor, String method, String parameters, String returnType, int value) {
            this.dex = dex; this.classDescriptor = classDescriptor; this.method = method; this.parameters = parameters; this.returnType = returnType; this.value = value;
        }
        public String key() { return dex + ":" + classDescriptor + "#" + method + "(" + parameters + ")" + returnType; }
        public String label() { return (classDescriptor.startsWith("L") ? classDescriptor.substring(1, classDescriptor.length() - 1).replace('/', '.') : classDescriptor) + "#" + method + " → " + ("V".equals(returnType) ? "void" : "Z".equals(returnType) ? (value == 1 ? "true" : "false") : String.valueOf(value)); }
    }

    public static String normalizeClass(String value) {
        if (value.startsWith("L") && value.endsWith(";")) return value;
        return "L" + value.replace('.', '/') + ";";
    }
}

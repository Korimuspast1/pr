package com.luckypather.core;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Optional host CLI for the same core used by the Android app. */
public final class Cli {
    private Cli() {}
    public static void main(String[] args) throws Exception {
        if (args.length == 0) { usage(); return; }
        if (args[0].equals("inspect") && args.length >= 2) { ApkTool.Inspection info = ApkTool.inspect(new File(args[1])); System.out.println(info.manifest.packageName + " " + info.manifest.versionName + " (versionCode=" + info.manifest.versionCode + ", targetSdk=" + info.manifest.targetSdk + ")"); System.out.println("DEX: " + info.dexNames); System.out.println("Methods: " + info.methods.size()); return; }
        if (args[0].equals("methods") && args.length >= 2) { ApkTool.Inspection info = ApkTool.inspect(new File(args[1])); List<DexFile.Method> methods = ApkTool.search(info, args.length > 2 ? args[2] : ""); for (DexFile.Method m : methods) System.out.println((m.patchable() ? "+ " : "- ") + m.dex + ":" + m.label()); return; }
        if (args[0].equals("suggest") && args.length >= 2) { ApkTool.Inspection info = ApkTool.inspect(new File(args[1])); for (PatchSuggestions.Suggestion suggestion : PatchSuggestions.suggest(info)) System.out.println(suggestion.method.dex + ":" + suggestion.label()); return; }
        if ((args[0].equals("patch") || args[0].equals("resign")) && args.length >= 3) {
            File input = new File(args[1]), output = new File(args[2]); File keys = new File(System.getProperty("user.home"), ".lucky-pather");
            List<DexFile.Patch> patches = new ArrayList<>(); ApkTool.Inspection info = ApkTool.inspect(input);
            for (int i = 3; i < args.length; i++) {
                if (args[i].equals("--key-dir") && i + 1 < args.length) { keys = new File(args[++i]); continue; }
                if (args[i].equals("--auto")) { for (PatchSuggestions.Suggestion suggestion : PatchSuggestions.suggest(info)) { boolean exists = false; for (DexFile.Patch old : patches) if (old.key().equals(suggestion.patch().key())) { exists = true; break; } if (!exists) patches.add(suggestion.patch()); } continue; }
                if (args[i].equals("--method") && i + 3 < args.length && args[i + 2].equals("--value")) {
                    String selector = args[i + 1]; String value = args[i + 3]; i += 3;
                    DexFile.Method method = ApkTool.select(info, selector, null); int parsed = parseValue(method, value);
                    patches.add(new DexFile.Patch(method, parsed)); continue;
                }
                throw new IOException("Неизвестный аргумент: " + args[i]);
            }
            ApkTool.patch(input, output, keys, patches); System.out.println("Готово: " + output.getAbsolutePath()); System.out.println("Ключ: " + keys.getAbsolutePath()); return;
        }
        if (args[0].equals("proxy")) { int port = args.length > 1 ? Integer.parseInt(args[1]) : LocalProxy.DEFAULT_PORT; boolean purchased = args.length < 3 || !args[2].equals("false"); final LocalProxy proxy = new LocalProxy(port, purchased, new LocalProxy.Listener() { public void event(String message) { System.out.println(message); } }); proxy.start(); Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() { public void run() { proxy.close(); } })); System.out.println("Ctrl+C для остановки; http://127.0.0.1:" + proxy.port() + "/health"); while (proxy.running()) Thread.sleep(1000); return; }
        usage();
    }
    private static int parseValue(DexFile.Method method, String value) throws IOException {
        if (method.returnType.equals("V")) { if (value.equalsIgnoreCase("void") || value.equals("0")) return 0; throw new IOException("Для void используйте --value void"); }
        if (method.returnType.equals("Z")) { if (value.equalsIgnoreCase("true") || value.equals("1")) return 1; if (value.equalsIgnoreCase("false") || value.equals("0")) return 0; throw new IOException("Для boolean используйте true/false"); }
        if (method.returnType.equals("I")) { try { return Integer.parseInt(value); } catch (NumberFormatException e) { throw new IOException("Для int нужен целочисленный результат"); } }
        throw new IOException("Этот тип результата не поддерживается: " + method.returnType);
    }
    private static void usage() { System.out.println("Lucky Pather core (JDK 8+)\n  inspect input.apk\n  methods input.apk [filter|*]\n  suggest input.apk\n  patch input.apk output.apk [--key-dir DIR] [--auto] [--method class#method --value true|false|int|void]...\n  resign input.apk output.apk [--key-dir DIR]\n  proxy [port] [true|false]"); }
}

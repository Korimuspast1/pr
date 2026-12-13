package com.luckypather.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Conservative, opt-in suggestions for recognizable local checks. */
public final class PatchSuggestions {
    public static final int LIMIT = 50;
    private PatchSuggestions() {}

    public static final class Suggestion {
        public final DexFile.Method method;
        public final int value;
        public final String reason;
        public final int priority;
        Suggestion(DexFile.Method method, int value, String reason, int priority) { this.method = method; this.value = value; this.reason = reason; this.priority = priority; }
        public DexFile.Patch patch() { return new DexFile.Patch(method, value); }
        public String label() { return reason + " · " + method.label() + " → " + (method.returnType.equals("V") ? "void" : method.returnType.equals("Z") ? (value == 1 ? "true" : "false") : String.valueOf(value)); }
    }

    public static List<Suggestion> suggest(ApkTool.Inspection inspection) {
        List<Suggestion> result = new ArrayList<>(); Set<String> seen = new HashSet<>();
        for (DexFile.Method method : inspection.methods) {
            Suggestion suggestion = suggest(method, inspection.manifest.packageName);
            if (suggestion != null && seen.add(method.key())) result.add(suggestion);
        }
        Collections.sort(result, new Comparator<Suggestion>() { public int compare(Suggestion a, Suggestion b) { int p = Integer.compare(b.priority, a.priority); return p == 0 ? a.method.label().compareTo(b.method.label()) : p; } });
        if (result.size() > LIMIT) return new ArrayList<>(result.subList(0, LIMIT));
        return result;
    }

    public static Suggestion suggest(DexFile.Method method, String packageName) {
        if (!owned(method.className(), packageName) || !method.patchable()) return null;
        String name = method.name.toLowerCase(Locale.ROOT).replace("_", "");
        if (name.startsWith("<") || name.contains("test") || name.contains("mock")) return null;
        if (method.returnType.equals("Z")) {
            if (oneOf(name, "issignatureinvalid", "issignaturemismatch", "istampered", "isadsenabled", "shouldshowads", "shouldshowad", "shouldshowinterstitial", "adsenabled", "showads")) return candidate(method, 0, name.contains("ad") || name.contains("interstitial") ? "Реклама" : "Проверка подписи", 3);
            if (oneOf(name, "issignaturevalid", "isvalidsignature", "verifysignature", "checksignature", "validatesignature", "verifyappsignature", "checkappsignature")) return candidate(method, 1, "Проверка подписи", 3);
            if (oneOf(name, "ispurchased", "ispurchaseditem", "haspurchase", "haspurchased", "ispremium", "ispremiumuser", "ispro", "isprouser", "ispaid", "ispaiduser", "isunlocked", "hasentitlement", "islicensed", "islicensevalid", "haslicense", "isfullversion", "isproversion", "haspremium", "haspremiumaccess", "hasproaccess", "isadfree", "isadsdisabled", "isfeatureunlocked", "hasfeature", "canaccesspremium")) return candidate(method, 1, "Локальная покупка/лицензия", 2);
        }
        if (method.returnType.equals("V") && oneOf(name, "verifysignature", "checksignature", "validatesignature", "verifyappsignature", "checkappsignature", "verifylicense", "checklicense", "validatelicense", "verifypurchase", "checkpurchase")) return candidate(method, 0, "Проверка/лицензия", 3);
        if (method.returnType.equals("I")) {
            if (oneOf(name, "getpurchasestate", "purchasestate", "getbillingstate", "billingstate")) return candidate(method, 1, "Локальная покупка (код 1)", 2);
            if (oneOf(name, "checksignature", "verifysignature", "validatesignature", "checkappsignature", "verifyappsignature", "getlicensestatus", "licensestatus")) return candidate(method, 0, "Проверка подписи/лицензии (код 0)", 3);
        }
        return null;
    }

    private static Suggestion candidate(DexFile.Method method, int value, String reason, int priority) { return method.problem(value) == null ? new Suggestion(method, value, reason, priority) : null; }
    private static boolean oneOf(String value, String... options) { for (String option : options) if (value.equals(option)) return true; return false; }
    private static boolean owned(String className, String packageName) {
        if (packageName == null || packageName.isEmpty() || className == null || className.isEmpty()) return false;
        String lower = className.toLowerCase(Locale.ROOT);
        if (lower.startsWith("android.") || lower.startsWith("androidx.") || lower.startsWith("kotlin.") || lower.startsWith("java.") || lower.startsWith("com.google.") || lower.startsWith("com.android.") || lower.startsWith("org.jetbrains.")) return false;
        if (className.equals(packageName) || className.startsWith(packageName + ".")) return true;
        int dot = className.lastIndexOf('.');
        if (dot <= 0) return false;
        String classPackage = className.substring(0, dot);
        return classPackage.contains(".") && packageName.startsWith(classPackage + ".");
    }
}

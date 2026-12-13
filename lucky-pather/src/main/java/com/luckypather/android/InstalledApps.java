package com.luckypather.android;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Lists visible installed packages; reading their base APK does not require root. */
public final class InstalledApps {
    private InstalledApps() {}

    public static final class App {
        public final String label, packageName, sourceDir;
        public final boolean system, split;
        App(String label, String packageName, String sourceDir, boolean system, boolean split) { this.label = label; this.packageName = packageName; this.sourceDir = sourceDir; this.system = system; this.split = split; }
        public String display() { return label + "\n" + packageName + (system ? " · система" : "") + (split ? " · split APK" : "") + (sourceDir == null || sourceDir.isEmpty() ? " · APK недоступен" : ""); }
        public boolean matches(String query) { String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT); return q.isEmpty() || label.toLowerCase(Locale.ROOT).contains(q) || packageName.toLowerCase(Locale.ROOT).contains(q); }
    }

    public static List<App> list(PackageManager manager) {
        List<App> result = new ArrayList<>();
        for (ApplicationInfo info : manager.getInstalledApplications(0)) {
            String label = info.packageName;
            try { CharSequence loaded = info.loadLabel(manager); if (loaded != null && loaded.length() != 0) label = loaded.toString(); } catch (Exception ignored) {}
            boolean system = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0 || (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
            boolean split = info.splitSourceDirs != null && info.splitSourceDirs.length != 0;
            result.add(new App(label, info.packageName, info.sourceDir, system, split));
        }
        Collections.sort(result, new Comparator<App>() { public int compare(App a, App b) { int label = a.label.compareToIgnoreCase(b.label); return label == 0 ? a.packageName.compareTo(b.packageName) : label; } });
        return result;
    }
}

package cocaser.app;

import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import java.io.File;
import android.os.Vibrator;
import android.webkit.JavascriptInterface;

public class NativeBridge {
    private final Context ctx;

    public NativeBridge(Context ctx) {
        this.ctx = ctx;
    }

    @JavascriptInterface
    public String getPref(String key) {
        if (key == null) return "";
        SharedPreferences sp = ctx.getSharedPreferences("cocaser_prefs", Context.MODE_PRIVATE);
        String v = sp.getString(key, "");
        return v != null ? v : "";
    }

    @JavascriptInterface
    public void setPref(String key, String val) {
        if (key == null) return;
        SharedPreferences sp = ctx.getSharedPreferences("cocaser_prefs", Context.MODE_PRIVATE);
        SharedPreferences.Editor ed = sp.edit();
        if (val == null || val.isEmpty()) {
            ed.remove(key);
        } else {
            ed.putString(key, val);
        }
        ed.apply();
    }

    @JavascriptInterface
    public long startUpdate(String url) {
        try {
            if (url == null) return -1;
            SharedPreferences.Editor ed = ctx.getSharedPreferences("cocaser_prefs", Context.MODE_PRIVATE).edit();
            ed.putString("upd_state", "run");
            ed.putString("upd_prog", "0");
            ed.apply();
            new Thread(new DL(ctx, url)).start();
            return 1;
        } catch (Throwable t) {
            return -1;
        }
    }

    // Потоковая загрузка APK обновления: HttpURLConnection, прогресс в SharedPreferences
    static class DL implements Runnable {
        private final Context ctx;
        private final String url;
        DL(Context ctx, String url) { this.ctx = ctx; this.url = url; }
        private void setState(String state, String prog) {
            try {
                SharedPreferences.Editor ed = ctx.getSharedPreferences("cocaser_prefs", Context.MODE_PRIVATE).edit();
                ed.putString("upd_state", state);
                if (prog != null) ed.putString("upd_prog", prog);
                ed.apply();
            } catch (Throwable ignored) {}
        }
        public void run() {
            setState("run", "0");
            try {
                File dir = ctx.getExternalFilesDir("updates");
                if (dir == null) { setState("fail", null); return; }
                File tmp = new File(dir, "app.apk.tmp");
                File apk = new File(dir, "app.apk");
                apk.delete(); tmp.delete();
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                c.setInstanceFollowRedirects(true);
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setRequestProperty("User-Agent", "TelegramGifts-Updater");
                c.setRequestProperty("Accept", "application/octet-stream");
                if (c.getResponseCode() != 200) { setState("fail", null); return; }
                long total = c.getContentLengthLong();
                java.io.InputStream in = c.getInputStream();
                java.io.FileOutputStream out = new java.io.FileOutputStream(tmp);
                byte[] buf = new byte[8192];
                long done = 0; int last = -1, n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    done += n;
                    if (total > 0) {
                        int pct = (int) (done * 100 / total);
                        if (pct != last) { last = pct; setState("run", String.valueOf(pct)); }
                    }
                }
                in.close(); out.close();
                tmp.renameTo(apk);
                if (!apk.exists()) { setState("fail", null); return; }
                setState("done", "100");
            } catch (Throwable t) {
                setState("fail", null);
            }
        }
    }

    @JavascriptInterface
    public String updateState(long id) {
        try {
            if (id < 0) return "none";
            DownloadManager dm = (DownloadManager) ctx.getSystemService(Context.DOWNLOAD_SERVICE);
            Cursor c = dm.query(new DownloadManager.Query());
            if (c == null) return "none";
            String out = "none";
            int sCol = c.getColumnIndex("status");
            int iCol = c.getColumnIndex("_id");
            if (c.moveToFirst()) {
                do {
                    if (c.getLong(iCol) == id) {
                        int st = c.getInt(sCol);
                        out = st == DownloadManager.STATUS_SUCCESSFUL ? "done"
                            : st == DownloadManager.STATUS_FAILED ? "fail" : "run";
                        break;
                    }
                } while (c.moveToNext());
            }
            c.close();
            return out;
        } catch (Throwable t) {
            return "none";
        }
    }

    @JavascriptInterface
    public String installUpdate() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26
                    && !ctx.getPackageManager().canRequestPackageInstalls()) {
                Intent si = new Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES");
                si.setData(Uri.parse("package:cocaser.app"));
                si.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(si);
                return "settings";
            }
            File f = new File(ctx.getExternalFilesDir("updates"), "app.apk");
            if (!f.exists()) return "nofile";
            Intent it = new Intent(Intent.ACTION_VIEW);
            it.setDataAndType(Uri.parse("content://cocaser.app.updates/app.apk"),
                    "application/vnd.android.package-archive");
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ctx.startActivity(it);
            return "ok";
        } catch (Throwable t) {
            return "error";
        }
    }

    @JavascriptInterface
    public void vibrate(int ms) {
        try {
            if (ms <= 0) return;
            Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) {
                v.vibrate((long) ms);
            }
        } catch (Throwable ignored) {
        }
    }
}

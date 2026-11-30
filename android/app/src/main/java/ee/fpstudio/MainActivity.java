package ee.fpstudio;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.KeyEvent;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

public class MainActivity extends Activity {

    private WebView web;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        web = new WebView(this);
        web.setBackgroundColor(0xFF07070B);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setKeepScreenOn(false);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setTextZoom(100);

        web.addJavascriptInterface(new Bridge(), "AndroidBridge");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r == null ? null : r.getUrl();
                if (u != null && !"file".equals(u.getScheme()) && !"about".equals(u.getScheme())
                        && !"data".equals(u.getScheme()) && !"blob".equals(u.getScheme())) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, u));
                    } catch (Exception ignored) { }
                    return true;
                }
                return false;
            }
        });

        web.loadUrl("file:///android_asset/www/index.html");
        setContentView(web);

        getWindow().setStatusBarColor(0xFF07070B);
        getWindow().setNavigationBarColor(0xFF07070B);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && web != null && web.canGoBack()) {
            web.goBack();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
    }

    @Override
    protected void onPause() {
        if (web != null) web.onPause();
        super.onPause();
    }

    private void say(final String msg) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static byte[] decode(String dataUrl) {
        if (dataUrl == null) return null;
        int i = dataUrl.indexOf(',');
        String b64 = i >= 0 ? dataUrl.substring(i + 1) : dataUrl;
        return Base64.decode(b64, Base64.DEFAULT);
    }

    private static Bitmap bmp(String dataUrl) {
        byte[] b = decode(dataUrl);
        if (b == null) return null;
        return BitmapFactory.decodeByteArray(b, 0, b.length);
    }

    /** Сохраняет PNG в «Загрузки/FP Studio». */
    private boolean saveToDownloads(String dataUrl, String name) {
        Bitmap bm = bmp(dataUrl);
        if (bm == null) return false;
        String safe = (name == null || name.trim().isEmpty()) ? "fpstudio.png" : name.trim();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, safe);
            cv.put(MediaStore.Downloads.MIME_TYPE, "image/png");
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/FP Studio");
            cv.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return false;
            try {
                OutputStream os = getContentResolver().openOutputStream(uri);
                if (os == null) return false;
                bm.compress(Bitmap.CompressFormat.PNG, 100, os);
                os.flush(); os.close();
                cv.clear();
                cv.put(MediaStore.Downloads.IS_PENDING, 0);
                getContentResolver().update(uri, cv, null, null);
                return true;
            } catch (Exception e) {
                getContentResolver().delete(uri, null, null);
                return false;
            }
        } else {
            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            File out = new File(dir, safe);
            try {
                FileOutputStream fos = new FileOutputStream(out);
                bm.compress(Bitmap.CompressFormat.PNG, 100, fos);
                fos.flush(); fos.close();
                sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(out)));
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }

    /** Системное меню «Поделиться» с готовым PNG. */
    private boolean share(String dataUrl, String name) {
        Bitmap bm = bmp(dataUrl);
        if (bm == null) return false;
        String safe = (name == null || name.trim().isEmpty()) ? "fpstudio.png" : name.trim();
        File dir = new File(getCacheDir(), "share");
        if (!dir.exists() && !dir.mkdirs()) return false;
        File out = new File(dir, safe);
        try {
            FileOutputStream fos = new FileOutputStream(out);
            bm.compress(Bitmap.CompressFormat.PNG, 100, fos);
            fos.flush(); fos.close();
        } catch (Exception e) {
            return false;
        }
        Uri uri;
        try {
            uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", out);
        } catch (Exception e) {
            return false;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("image/png");
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.putExtra(Intent.EXTRA_SUBJECT, safe);
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Intent chooser = Intent.createChooser(send, "Поделиться иконкой");
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(chooser);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private class Bridge {
        @JavascriptInterface
        public boolean savePng(String dataUrl, String name) {
            boolean ok = saveToDownloads(dataUrl, name);
            say(ok ? "Сохранено в Загрузки/FP Studio" : "Не удалось сохранить");
            return ok;
        }

        @JavascriptInterface
        public boolean sharePng(String dataUrl, String name) {
            return share(dataUrl, name);
        }

        @JavascriptInterface
        public String platform() {
            return "android";
        }

        /** Открывает Oxygen Customizer, если он установлен. */
        @JavascriptInterface
        public boolean openOxygenCustomizer() {
            Intent i;
            try {
                i = getPackageManager().getLaunchIntentForPackage("It.dhd.oxygencustomizer");
            } catch (Exception e) {
                return false;
            }
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(i);
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }
}

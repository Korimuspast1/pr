package com.luckypather.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import com.luckypather.R;
import com.luckypather.core.ApkTool;
import com.luckypather.core.DexFile;
import com.luckypather.core.PatchSuggestions;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int OPEN = 1, SAVE = 2;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<DexFile.Patch> rules = new ArrayList<>();
    private ApkTool.Inspection inspection;
    private DexFile.Method selected;
    private File input, output;
    private String sourceName = "app";
    private TextView status, apkInfo, methodSummary, selectedText, proxyStatus;
    private EditText searchText, portText;
    private Spinner valueSpinner;
    private LinearLayout methods, rulesView;
    private Button installed, auto, addRule, patch, save, install, start, stop, check;
    private final BroadcastReceiver receiver = new BroadcastReceiver() { public void onReceive(Context context, Intent intent) { updateProxy(); } };

    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState); setContentView(R.layout.activity_main);
        status = findViewById(R.id.status); apkInfo = findViewById(R.id.apk_info); methodSummary = findViewById(R.id.method_summary); selectedText = findViewById(R.id.selected); proxyStatus = findViewById(R.id.proxy_status);
        searchText = findViewById(R.id.search_text); portText = findViewById(R.id.port); valueSpinner = findViewById(R.id.value); methods = findViewById(R.id.methods); rulesView = findViewById(R.id.rules);
        installed = findViewById(R.id.installed); auto = findViewById(R.id.auto); addRule = findViewById(R.id.add_rule); patch = findViewById(R.id.patch); save = findViewById(R.id.save); install = findViewById(R.id.install); start = findViewById(R.id.proxy_start); stop = findViewById(R.id.proxy_stop); check = findViewById(R.id.proxy_check);
        findViewById(R.id.open).setOnClickListener(new View.OnClickListener() { public void onClick(View v) { open(); } });
        installed.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showInstalled(); } });
        auto.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { autoSuggest(); } });
        findViewById(R.id.search).setOnClickListener(new View.OnClickListener() { public void onClick(View v) { renderMethods(); } });
        addRule.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { addRule(); } });
        patch.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { patch(); } });
        save.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { save(); } });
        install.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { install(); } });
        start.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { startProxy(); } });
        stop.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { startService(new Intent(MainActivity.this, ProxyService.class).setAction(ProxyService.ACTION_STOP)); } });
        check.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { checkProxy(); } });
        refresh();
    }

    protected void onStart() { super.onStart(); IntentFilter filter = new IntentFilter(ProxyService.ACTION_STATE); if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED); else registerReceiver(receiver, filter); updateProxy(); }
    protected void onStop() { unregisterReceiver(receiver); super.onStop(); }
    protected void onDestroy() { io.shutdownNow(); super.onDestroy(); }

    private void open() { Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT); intent.addCategory(Intent.CATEGORY_OPENABLE); intent.setType("*/*"); intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"application/vnd.android.package-archive", "application/octet-stream"}); startActivityForResult(intent, OPEN); }

    protected void onActivityResult(int requestCode, int resultCode, final Intent data) {
        super.onActivityResult(requestCode, resultCode, data); if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode == OPEN) importApk(data.getData());
        if (requestCode == SAVE && output != null) exportApk(data.getData());
    }

    private void importApk(final Uri uri) {
        status("Читаю APK…"); final String display = displayName(uri); final File target = new File(getCacheDir(), "input.apk");
        io.execute(new Runnable() { public void run() { try { copyUri(uri, target); scanTarget(target, display, null); } catch (final Exception e) { error(e); } } });
    }

    private void showInstalled() {
        status("Загружаю установленные приложения…");
        io.execute(new Runnable() { public void run() { try { final List<InstalledApps.App> apps = InstalledApps.list(getPackageManager()); main.post(new Runnable() { public void run() { showInstalledDialog(apps); } }); } catch (final Exception e) { error(e); } } });
    }

    private void showInstalledDialog(final List<InstalledApps.App> apps) {
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(12), dp(8), dp(12), dp(8));
        final EditText search = new EditText(this); search.setSingleLine(true); search.setHint("Название или package"); root.addView(search);
        final CheckBox system = new CheckBox(this); system.setText(R.string.show_system_apps); root.addView(system);
        final ListView list = new ListView(this); list.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(360))); root.addView(list);
        final ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1); list.setAdapter(adapter);
        final List<InstalledApps.App> filtered = new ArrayList<>();
        final Runnable render = new Runnable() { public void run() { filtered.clear(); adapter.clear(); for (InstalledApps.App app : apps) if ((system.isChecked() || !app.system) && app.matches(search.getText().toString())) { filtered.add(app); adapter.add(app.display()); } adapter.notifyDataSetChanged(); } };
        search.addTextChangedListener(new TextWatcher() { public void beforeTextChanged(CharSequence s, int start, int count, int after) {} public void onTextChanged(CharSequence s, int start, int before, int count) { render.run(); } public void afterTextChanged(Editable s) {} });
        system.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { public void onCheckedChanged(CompoundButton button, boolean checked) { render.run(); } });
        render.run();
        final AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Установленные приложения").setView(root).setNegativeButton("Закрыть", null).create();
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() { public void onItemClick(AdapterView<?> parent, View view, int position, long id) { if (position < 0 || position >= filtered.size()) return; final InstalledApps.App app = filtered.get(position); dialog.dismiss(); importInstalled(app); } });
        dialog.show(); status("Найдено приложений: " + apps.size() + ". Системные скрыты по умолчанию.");
    }

    private void importInstalled(final InstalledApps.App app) {
        if (app.sourceDir == null || app.sourceDir.isEmpty()) { status("APK этого приложения недоступен."); return; }
        if (app.system || app.split) {
            String warning = app.system ? "Это системное приложение. Копию можно анализировать, но установка поверх обычно запрещена без root." : "Это split APK. Доступен только base APK; для полноценной установки могут понадобиться split-файлы.";
            new AlertDialog.Builder(this).setTitle("Ограничение APK").setMessage(warning).setPositiveButton("Продолжить", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { copyInstalled(app); } }).setNegativeButton("Отмена", null).show();
        } else copyInstalled(app);
    }

    private void copyInstalled(final InstalledApps.App app) {
        status("Читаю " + app.label + "…"); final File target = new File(getCacheDir(), "input.apk");
        io.execute(new Runnable() { public void run() { try { try (InputStream in = new FileInputStream(app.sourceDir); OutputStream out = new FileOutputStream(target)) { copy(in, out); } scanTarget(target, app.packageName, app); } catch (final Exception e) { error(e); } } });
    }

    private void scanTarget(final File target, final String display, final InstalledApps.App app) throws Exception {
        final ApkTool.Inspection scanned = ApkTool.inspect(target);
        main.post(new Runnable() { public void run() {
            input = target; inspection = scanned; output = null; rules.clear(); selected = null;
            sourceName = display.replaceAll("(?i)\\.apk$", "").replaceAll("[^A-Za-z0-9._-]", "_"); if (sourceName.isEmpty()) sourceName = "app";
            apkInfo.setText(scanned.manifest.packageName + " · " + scanned.manifest.versionName + " · DEX: " + scanned.dexNames.size());
            String warning = app == null ? "" : app.system ? " Системное приложение: установка поверх может быть запрещена." : app.split ? " Split APK: доступен только base; установка может не работать." : "";
            status("APK прочитан. Найдено методов: " + scanned.methods.size() + "." + warning); renderMethods(); renderRules(); refresh();
        } });
    }

    private String displayName(Uri uri) { Cursor cursor = null; try { cursor = getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null); if (cursor != null && cursor.moveToFirst()) { String value = cursor.getString(0); if (value != null && !value.isEmpty()) return value; } } catch (Exception ignored) {} finally { if (cursor != null) cursor.close(); } return "app.apk"; }

    private void renderMethods() {
        methods.removeAllViews(); if (inspection == null) return;
        final List<DexFile.Method> matches = ApkTool.search(inspection, searchText.getText().toString());
        int shown = 0; for (final DexFile.Method method : matches) {
            if (shown >= 25) break;
            if (searchText.getText().toString().trim().isEmpty() && method.score() <= 0 && shown >= 8) break;
            final Button button = new Button(this); button.setAllCaps(false); button.setText((method.patchable() ? "• " : "× ") + method.label() + "\n" + method.dex); button.setTextColor(getColor(method.patchable() ? R.color.text : R.color.muted)); button.setBackgroundColor(getColor(R.color.panel)); button.setPadding(dp(10), dp(8), dp(10), dp(8)); button.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START); button.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { select(method); } }); methods.addView(button); shown++;
        }
        methodSummary.setText("Показано " + shown + " из " + matches.size() + ". * — показать все; поиск по классу или методу.");
    }

    private void select(DexFile.Method method) {
        selected = method; selectedText.setText(method.label() + "\n" + method.dex); List<String> options = new ArrayList<>();
        if (method.returnType.equals("Z")) { options.add("true (1)"); options.add("false (0)"); }
        else if (method.returnType.equals("I")) { options.add("0"); options.add("1"); options.add("-1"); }
        else if (method.returnType.equals("V")) options.add("void — ничего не делать");
        else options.add("Неподдерживаемый тип: " + method.returnType);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, options); valueSpinner.setAdapter(adapter);
        PatchSuggestions.Suggestion suggestion = inspection == null ? null : PatchSuggestions.suggest(method, inspection.manifest.packageName);
        if (suggestion != null) { if (method.returnType.equals("Z")) valueSpinner.setSelection(suggestion.value == 1 ? 0 : 1); else if (method.returnType.equals("I")) valueSpinner.setSelection(suggestion.value == 0 ? 0 : suggestion.value == 1 ? 1 : 2); }
        else if (method.returnType.equals("Z") && method.name.toLowerCase(Locale.ROOT).matches(".*(invalid|tamper|fail|mismatch|blocked).*")) valueSpinner.setSelection(1);
        else if (method.returnType.equals("I") && method.name.toLowerCase(Locale.ROOT).matches(".*(purchase|premium|billing|entitlement|paid|bought).*")) valueSpinner.setSelection(1);
        String problem = method.problem(0); if (problem != null && !(method.returnType.equals("Z") && method.problem(1) == null)) status(problem); else status("Выбран метод. Укажите результат и добавьте правило."); refresh();
    }

    private void addRule() {
        if (selected == null) { status("Сначала выберите метод."); return; }
        int value = 0; if (selected.returnType.equals("Z")) value = valueSpinner.getSelectedItemPosition() == 0 ? 1 : 0; else if (selected.returnType.equals("I")) value = valueSpinner.getSelectedItemPosition() == 0 ? 0 : valueSpinner.getSelectedItemPosition() == 1 ? 1 : -1;
        String problem = selected.problem(value); if (problem != null) { status(problem); return; }
        DexFile.Patch rule = new DexFile.Patch(selected, value); if (!addRuleIfNew(rule)) { status("Это правило уже добавлено."); return; }
        renderRules(); status("Правило добавлено: " + rule.label()); refresh();
    }

    private boolean addRuleIfNew(DexFile.Patch rule) { for (DexFile.Patch old : rules) if (old.key().equals(rule.key())) return false; rules.add(rule); return true; }

    private void autoSuggest() {
        if (inspection == null) { status("Сначала выберите APK."); return; }
        final List<PatchSuggestions.Suggestion> suggestions = PatchSuggestions.suggest(inspection);
        if (suggestions.isEmpty()) { status("Автоподбор не нашёл распознаваемых методов в коде приложения. Используйте поиск вручную."); return; }
        String[] labels = new String[suggestions.size()]; final boolean[] checked = new boolean[suggestions.size()];
        for (int i = 0; i < suggestions.size(); i++) { labels[i] = suggestions.get(i).label(); checked[i] = true; }
        new AlertDialog.Builder(this).setTitle("Найдено: " + suggestions.size()).setMessage("Только распознаваемые локальные методы. Снимите ненужные; серверные проверки не определяются.").setMultiChoiceItems(labels, checked, new DialogInterface.OnMultiChoiceClickListener() { public void onClick(DialogInterface dialog, int which, boolean isChecked) { checked[which] = isChecked; } })
                .setPositiveButton("Добавить", new DialogInterface.OnClickListener() { public void onClick(DialogInterface dialog, int which) { addSuggestions(suggestions, checked, false); } })
                .setNeutralButton("Добавить и собрать", new DialogInterface.OnClickListener() { public void onClick(DialogInterface dialog, int which) { addSuggestions(suggestions, checked, true); } })
                .setNegativeButton("Отмена", null).show();
    }

    private void addSuggestions(List<PatchSuggestions.Suggestion> suggestions, boolean[] checked, boolean build) {
        int count = 0; for (int i = 0; i < suggestions.size(); i++) if (checked[i] && addRuleIfNew(suggestions.get(i).patch())) count++;
        renderRules(); refresh(); status("Добавлено правил: " + count + ". Проверьте список перед установкой.");
        if (build && !rules.isEmpty()) patchNow();
    }

    private void renderRules() { rulesView.removeAllViews(); for (final DexFile.Patch rule : rules) { Button button = new Button(this); button.setAllCaps(false); button.setText(rule.label() + "\n" + rule.dex + " · удалить"); button.setTextColor(getColor(R.color.text)); button.setBackgroundColor(getColor(R.color.panel)); button.setPadding(dp(10), dp(8), dp(10), dp(8)); button.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { rules.remove(rule); renderRules(); refresh(); } }); rulesView.addView(button); } }

    private void patch() {
        if (input == null || inspection == null) { status("Сначала выберите APK."); return; }
        if (rules.isEmpty()) { new AlertDialog.Builder(this).setTitle("Правил нет").setMessage("Без правил будет создана только переподписанная копия. Продолжить?").setPositiveButton("Переподписать", (d, w) -> patchNow()).setNegativeButton("Отмена", null).show(); return; }
        patchNow();
    }

    private void patchNow() {
        status("Собираю и подписываю копию…"); patch.setEnabled(false); final File source = input; final List<DexFile.Patch> copy = new ArrayList<>(rules); final File keyDir = new File(getFilesDir(), "signer"); final File directory = new File(getCacheDir(), "patched");
        io.execute(new Runnable() { public void run() { try { if (!directory.exists() && !directory.mkdirs()) throw new Exception("Не удалось создать каталог вывода"); final File target = new File(directory, "patched.apk"); ApkTool.patch(source, target, keyDir, copy); main.post(new Runnable() { public void run() { output = target; status("Готово: " + target.getName() + " · " + target.length() + " байт. Оригинал не изменён."); refresh(); } }); } catch (final Exception e) { error(e); } finally { main.post(new Runnable() { public void run() { patch.setEnabled(true); } }); } } });
    }

    private void save() { if (output == null) return; Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT); intent.addCategory(Intent.CATEGORY_OPENABLE); intent.setType("application/vnd.android.package-archive"); intent.putExtra(Intent.EXTRA_TITLE, sourceName + "-patched.apk"); startActivityForResult(intent, SAVE); }
    private void exportApk(final Uri uri) { final File file = output; io.execute(new Runnable() { public void run() { try (InputStream in = new FileInputStream(file); OutputStream out = getContentResolver().openOutputStream(uri, "wt")) { if (out == null) throw new Exception("Не удалось открыть файл для сохранения"); copy(in, out); status("APK сохранён."); } catch (final Exception e) { error(e); } } }); }

    private void install() {
        if (output == null) return;
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) { new AlertDialog.Builder(this).setTitle("Разрешение на установку").setMessage("Android требует разрешить установку из Lucky Pather. После этого нажмите «Установить» ещё раз.").setPositiveButton("Открыть настройки", (d, w) -> startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())))).setNegativeButton("Отмена", null).show(); return; }
        try { Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", output); Intent intent = new Intent(Intent.ACTION_VIEW); intent.setDataAndType(uri, "application/vnd.android.package-archive"); intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(intent); } catch (Exception e) { error(e); }
    }

    private void startProxy() { int port; try { port = Integer.parseInt(portText.getText().toString().trim()); if (port < 1 || port > 65535) throw new NumberFormatException(); } catch (Exception e) { status("Порт должен быть от 1 до 65535."); return; } if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 3); Intent intent = new Intent(this, ProxyService.class).setAction(ProxyService.ACTION_START).putExtra(ProxyService.EXTRA_PORT, port); if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent); }
    private void checkProxy() { final int port; try { port = Integer.parseInt(portText.getText().toString().trim()); } catch (Exception e) { status("Неверный порт."); return; } io.execute(new Runnable() { public void run() { try { URL url = new URL("http://127.0.0.1:" + port + "/health"); HttpURLConnection connection = (HttpURLConnection) url.openConnection(); connection.setConnectTimeout(3000); connection.setReadTimeout(3000); try { int code = connection.getResponseCode(); InputStream in = code >= 400 ? connection.getErrorStream() : connection.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream(); if (in != null) copy(in, out); status("HTTP " + code + ": " + out.toString("UTF-8")); } finally { connection.disconnect(); } } catch (final Exception e) { error(e); } } }); }
    private void updateProxy() { proxyStatus.setText(ProxyService.running() ? "Работает: http://127.0.0.1:" + ProxyService.port() + "/purchase?sku=demo\n" + ProxyService.last() : ProxyService.last()); start.setEnabled(!ProxyService.running()); stop.setEnabled(ProxyService.running()); }
    private void refresh() { auto.setEnabled(inspection != null); addRule.setEnabled(selected != null && selected.patchable()); patch.setEnabled(input != null); save.setEnabled(output != null); install.setEnabled(output != null); if (inspection == null) methodSummary.setText("Сначала выберите APK."); if (selected == null) selectedText.setText("Метод не выбран"); updateProxy(); }
    private void copyUri(Uri uri, File target) throws Exception { try (InputStream in = getContentResolver().openInputStream(uri); OutputStream out = new FileOutputStream(target)) { if (in == null) throw new Exception("Не удалось открыть APK"); copy(in, out); } }
    private static void copy(InputStream in, OutputStream out) throws Exception { byte[] buffer = new byte[64 * 1024]; int n; while ((n = in.read(buffer)) >= 0) out.write(buffer, 0, n); }
    private int dp(int value) { return (int) (value * getResources().getDisplayMetrics().density); }
    private void status(final String value) { main.post(new Runnable() { public void run() { status.setText(value); } }); }
    private void error(final Exception e) { main.post(new Runnable() { public void run() { String message = e.getMessage() == null ? e.toString() : e.getMessage(); status.setText("Ошибка: " + message); Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show(); } }); }
}

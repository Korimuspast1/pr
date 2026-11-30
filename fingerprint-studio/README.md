# FP Studio — иконки отпечатка для OnePlus Nord CE5 (OxygenOS 16)

**Что это.** Студия, в которой видно живое превью иконки отпечатка прямо на макете экрана
блокировки, есть все **60 реальных пресетов** из Oxygen Customizer, и можно поставить
**любой символ** — текст, эмодзи, цифры, иероглифы или свою картинку. Результат
выгружается прозрачным PNG 512×512, который принимает модуль как «свою картинку».

**Чего это не делает.** Иконку отпечатка рисует SystemUI, поэтому обычное приложение
поменять её не может. Внутри приложения есть полная инструкция: путь без рута
(штатные анимации) и путь с root + LSPosed + Oxygen Customizer.

---

## Запуск веб-версии

```bash
cd fingerprint-studio
python3 -m http.server 8080 --bind 0.0.0.0
# → http://localhost:8080
```

Статический сайт без сборки: `index.html` + `styles.css` + `app.js` + `assets/presets/`.

## Сборка APK

APK собирается на GitHub Actions — в `.github/workflows/build-fpstudio.yml`:

1. веб-приложение копируется в `android/app/src/main/assets/www/`;
2. ставится Gradle 8.7 и Android SDK 34;
3. `gradle assembleDebug` собирает `ee.fpstudio` (WebView-обёртка);
4. APK попадает в артефакт `FPStudio-apk`.

Локально (если есть Android SDK):

```bash
cd android
gradle assembleDebug
# android/app/build/outputs/apk/debug/app-debug.apk
```

APK работает полностью офлайн: все 60 превью зашиты в ассеты.
Сохранение идёт в «Загрузки/FP Studio», «Поделиться» открывает системное меню.

## Возможности

- Превью на реалистичном экране блокировки + анимация разблокировки по тапу.
- 60 пресетов Oxygen Customizer с превью, поиском и избранным.
- Любой текст/эмодзи/символ: размер, поворот, цвет (включая свой), свечение, кольцо, смещение.
- Своя картинка (PNG/WebP/JPG/SVG) с масштабом и поворотом.
- Общие настройки: масштаб, прозрачность, позиция по Y, подложка, анимация, фон превью.
- Экспорт PNG 512×512 с прозрачным фоном + системный «Поделиться».
- Штатные анимации OxygenOS 15/16 (Ring, Ripple, Stripe, Cosmos, Energy, Fireworks,
  Magic, Wormhole) с живыми CSS-превью и путём в настройках.
- Подробная инструкция установки и список того, что на OxygenOS 16 **не** работает.

## Источники

- [Oxygen Customizer (GitHub)](https://github.com/DHD2280/Oxygen-Customizer) — модуль и 60 пресетов
- [Релизы и APK модуля](https://github.com/DHD2280/Oxygen-Customizer/releases)
- [OnePlus: расширенные иконки отпечатка в 16.0.9.400](https://community.oneplus.com/thread/2174141201710579720)
- [OnePlus: OxygenOS 16 для Nord CE5](https://community.oneplus.com/thread/2002382425660850177)

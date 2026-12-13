# Lucky Pather (Android, без root)

Отдельный Android-модуль в репозитории. Сканер `:app` не изменён. Это собственный минимальный инструмент, не копия Lucky Patcher и не универсальный обход защит.

## Что реально работает

- Выбор самостоятельного `.apk` через системный файловый диалог или из списка установленных приложений; исходный файл не изменяется. Системные приложения можно показать отдельно; split APK помечаются.
- Чтение `AndroidManifest.xml` (package, версия, SDK), списка `classes.dex`/`classes2.dex`/… и методов DEX 035–041.
- Поиск методов по имени/классу и автоподбор распознаваемых локальных проверок (`signature`, `license`, `purchase`, `premium`, `billing`, некоторые рекламные флаги). Подсказки показываются до применения и их можно снять; обфусцированные методы можно искать вручную.
- Выбранные правила: `boolean → true/false`, `int → 0/1/-1` в интерфейсе (CLI поддерживает любое 32-битное значение, если хватает инструкций), `void → ничего не делать`. Можно добавить несколько методов из разных DEX. Конструкторы, native/abstract и неподдерживаемые типы не патчатся.
- Вывод новой копии, подпись APK Signature Scheme v2 (RSA-2048/SHA-256), сохранение через системный диалог или установка через системный установщик. Старая подпись удаляется; ключ генерируется один раз и хранится в приватном каталоге приложения. Ключ не включён в репозиторий и не экспортируется автоматически.
- Локальный HTTP-мок/прокси на `127.0.0.1:18765` (порт можно менять), с foreground-сервисом Android. Внешние соединения не открываются, HTTPS/CONNECT не туннелируется.

## Важные ограничения

- **Без root нельзя менять данные другого приложения напрямую**: Android изолирует приватные файлы и базы. Инструмент патчит APK, а не `SharedPreferences`/базу уже установленного приложения.
- **Проверка подписи внутри приложения** и подпись APK — разные вещи. Новая подпись позволяет установить модифицированную копию, но не отменяет сравнение с оригинальным сертификатом внутри кода. Для такого сравнения нужно выбрать конкретный Java/DEX-метод и заменить результат; встроенные/inline/native/обфусцированные проверки не определяются автоматически.
- **Локальные покупки**: можно заменить известный Java/DEX-метод, который возвращает флаг/код покупки. Если покупка определяется сервером, Google Play Billing, защищённым нативным кодом или неизвестной логикой, патчер не обещает результат. Локальный HTTP-мок полезен только для тестовых приложений, которые явно обращаются к нему; он не подменяет Google Play и не расшифровывает HTTPS.
- **Установка**: подпись отличается от оригинала. Обновить оригинальное приложение поверх обычно нельзя: нужно удалить его или использовать отдельный package ID/тестовый APK. Удаление может стереть данные; сделайте резервную копию самостоятельно. Не удаляйте оригинал, если он вам нужен.
- Поддерживаются самостоятельные APK, не `.apks`/`.xapk`/split/config APK. Установленные split-приложения можно открыть для анализа base APK, но полноценная установка может требовать остальные split-файлы. Системные приложения показываются по отдельной опции и обычно нельзя заменить без root. Для APK с `classes.dex` размером более 64 МБ или ZIP64 инструмент вернёт ошибку. APK v2 подписывается заново; v1/v3/v3.1 подписи оригинала не сохраняются. Android 9+ поддерживает v2; для старых устройств инструмент не предназначен. Для совместимости ZIP-записи сохраняются без сжатия, поэтому копия может быть больше исходника.
- Используйте APK, которые вам разрешено изменять (например, собственные или тестовые). Не используйте сторонние защищённые приложения без разрешения владельца.

## Android-сборка

В Android Studio откройте корень репозитория и соберите `:lucky-pather:assembleDebug`, либо с установленным Gradle 8.11.1 и Android SDK 35:

```bash
gradle :lucky-pather:testDebugUnitTest :lucky-pather:assembleDebug
```

APK: `lucky-pather/build/outputs/apk/debug/lucky-pather-debug.apk`. В репозитории нет wrapper JAR; GitHub Actions устанавливает Gradle отдельно. Для установки на телефон включите установку из этого источника; root не нужен.

## Локальный HTTP-мок

По умолчанию неизвестный SKU считается купленным (`purchaseState=1`), состояние можно переопределить для каждого SKU. Сервер слушает только `127.0.0.1` и не пересылает внешний трафик.

```text
GET  /health
GET  /purchase?sku=demo
POST /purchase                 {"sku":"demo","purchased":true}
DELETE /purchase?sku=demo
GET  /purchases
POST /reset
```

Пример ответа: `{"sku":"demo","purchaseState":1,"purchaseToken":"local-demo","mock":true}`. `purchaseState=0` означает «не куплено». Это собственный формат тестового мока, не протокол Google Play. `CONNECT` возвращает `501`. Для другого приложения на том же устройстве нужен доступ к loopback и разрешение на cleartext HTTP в его network security config (если оно не разрешено по умолчанию).

## Host CLI и тесты без Android SDK

Нужен JDK 8+ (`javac`). Ядро не использует Android API.

```bash
./lucky-pather/test-core.sh
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -d /tmp/lucky-core $(find lucky-pather/src/main/java/com/luckypather/core -name '*.java')
java -Dfile.encoding=UTF-8 -cp /tmp/lucky-core com.luckypather.core.Cli inspect input.apk
java -Dfile.encoding=UTF-8 -cp /tmp/lucky-core com.luckypather.core.Cli methods input.apk signature
java -Dfile.encoding=UTF-8 -cp /tmp/lucky-core com.luckypather.core.Cli suggest input.apk
java -Dfile.encoding=UTF-8 -cp /tmp/lucky-core com.luckypather.core.Cli patch input.apk output.apk --key-dir /tmp/lucky-key --auto
java -Dfile.encoding=UTF-8 -cp /tmp/lucky-core com.luckypather.core.Cli patch input.apk output.apk --key-dir /tmp/lucky-key --method 'com.example.License#isValid' --value true
java -Dfile.encoding=UTF-8 -cp /tmp/lucky-core com.luckypather.core.Cli proxy 18765 true
```

`--method` можно повторять; `--auto` добавляет только распознаваемые локальные методы из кода приложения. Для перегрузок укажите полную сигнатуру: `classes.dex:com.example.License#isValid(Ljava/lang/String;)Z`. Без `--method` команда `patch` только переподписывает APK; есть также `resign`. Ключ на хосте по умолчанию `~/.lucky-pather`; не публикуйте `signer.key`.

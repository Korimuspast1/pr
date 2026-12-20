# Phone Agent

Android AI-агент как opencode/Skyway для телефона: чат с OpenAI-compatible API, работа с файлами и локальными командами. Приложение не использует Compose, AndroidX или другие внешние UI-библиотеки — это упрощает локальную сборку.

## Что умеет

- тёмный экран чата и настройки по референсу;
- OpenAI-совместимый `/chat/completions` с tool-calling;
- автоматическая загрузка моделей из `/models` после сохранения провайдера;
- выбор модели, режимы «Авто», «Только чтение» и «Без инструментов»;
- сессии с сохранением истории;
- файловый браузер и выбор рабочей папки;
- инструменты `list_files`, `read_file`, `write_file`, `edit_file`, `delete_file`, `move_file`, `make_dir`, `search_files`;
- `run_command`, `launch_app`, `open_file` и `install_apk`;
- голосовой ввод, озвучивание ответов и уведомления;
- русский и английский интерфейс.

## Установка APK

Готовый подписанный release APK: `agent/release/PhoneAgent-release.apk`. На Android разрешите установку из неизвестных источников и доступ к файлам, если агенту нужна общая память.

APK подписан локальным временным ключом для проверки сборки. Для постоянной публикации используйте свой keystore; команда сборки поддерживает `KEYSTORE_PATH`, `KEYSTORE_PASS`, `KEY_ALIAS` и `KEY_PASS`.

## Настройка провайдера

1. Откройте **Настройки → Подключения**.
2. Укажите Base URL, например `https://api.openai.com/v1` или адрес локального OpenAI-compatible сервера.
3. API key можно оставить пустым для локального сервера без авторизации; для облачного API укажите ключ.
4. Нажмите **Сохранить и загрузить модели**. Приложение запросит `/models`, сохранит список и выберет первую модель, если прежняя не подходит.
5. Модель можно выбрать в чате через **Модель** или на экране **Модели**. Если `/models` недоступен, модель можно ввести вручную.

Ключ хранится в локальных настройках приложения и отправляется только на указанный Base URL. Не публикуйте ключ в репозитории.

## Рабочая папка и доступ

В чате нажмите **Выбрать папку…**. Для доступа ко всему общему хранилищу Android запросит отдельное системное разрешение. Файловые инструменты ограничены выбранной рабочей папкой; абсолютные пути вне неё отклоняются.

Команды выполняются через `/system/bin/sh` внутри песочницы Android. Приложение не получает root и не может обойти системные ограничения. Установка APK открывает системный installer; запуск приложения — по package name.

## Локальная release-сборка

Скрипт `build-local.sh` использует `kotlinc`, `aapt2`, D8/R8, `apksigner` и `keytool`; скачанные инструменты не коммитятся. В этой среде проверенные пути по умолчанию:

```bash
agent/build-local.sh
```

Если инструменты находятся в других каталогах, задайте переменные:

```bash
export ANDROID_JAR=/path/to/android-35.jar
export KOTLIN_HOME=/path/to/kotlin-compiler
export KOTLINC="$KOTLIN_HOME/bin/kotlinc"
export D8_JAR=/path/to/d8.jar
export AAPT2=/path/to/aapt2
export APKSIGNER_JAR=/path/to/apksigner.jar
export JAVA_HOME=/path/to/jdk-17
agent/build-local.sh
```

Для локальной сборки использованы Kotlin 1.9.22, Android API 35, minSdk 26 и targetSdk 35. Итог: `agent/release/PhoneAgent-release.apk`.

## Gradle / CI

Самостоятельный Gradle-проект находится в `agent/`. Сборка:

```bash
cd agent
gradle --no-daemon :app:assembleRelease
```

Workflow `.github/workflows/phone-agent.yml` собирает, выравнивает и подписывает APK, загружает артефакт и при push или ручном запуске публикует pre-release `phone-agent-latest`.

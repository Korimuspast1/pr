# Numera — маркетплейс виртуальных и красивых номеров

Мобильное Android-приложение (Jetpack Compose + Material 3) в духе Fragment для публикации и просмотра номеров в реальном времени через Firebase.

## Возможности
- **Регистрация и вход** по email и паролю (Firebase Auth, сброс пароля).
- **Лента номеров** с живой синхронизацией (Firestore snapshot listeners + офлайн-кеш), поиском по номеру, описанию и `@handle`, фильтрацией «Все / Продажа / Аукцион» и пустым состоянием.
- **Публикация номера** (продажа или аукцион на 1 / 3 / 7 дней, валюты `TON`, `USDT`, `RUB`, `USD`, предпросмотр карточки).
- **Карточка номера** и **профиль** с редактированием `@handle` и списком своих объявлений.

## Настройка Firebase
1. В Firebase Console включите **Authentication → Sign-in method → Email/Password**.
2. Создайте базу **Cloud Firestore** в production mode.
3. Скопируйте правила из [`../firebase/firestore.rules`](../firebase/firestore.rules) во вкладку **Firestore Database → Rules** и нажмите **Publish**.
4. Создайте композитный индекс из [`../firebase/firestore.indexes.json`](../firebase/firestore.indexes.json) (`listings`: `sellerId ASC`, `createdAt DESC`) — либо перейдите по ссылке из ошибки Firestore при первом открытии профиля, либо задеплойте через Firebase CLI:
   ```bash
   firebase deploy --only firestore:rules,firestore:indexes
   ```

## Сборка
```bash
./gradlew :numera:assembleDebug
```
Конфигурация клиента Firebase лежит в `numera/google-services.json` (applicationId `com.frament`).

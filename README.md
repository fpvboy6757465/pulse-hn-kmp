# Pulse KMP

Второй, нативный клиент Hacker News **Pulse** на **Kotlin Multiplatform + Compose Multiplatform**:
одна общая логика и один UI для **Android**, **Windows** и **Linux**.

## Что умеет

- ленты **Топ / Новые / Лучшие** через официальный Hacker News API;
- постраничная загрузка по 8 историй, до 4 параллельных запросов;
- TTL-кэш лент (5 минут) и историй (30 минут) в локальном хранилище;
- офлайн-fallback: при недоступном API показывается устаревший кэш с пометкой;
- закладки сохраняются локально и доступны без сети;
- карточки историй: домен, относительное время, рейтинг, автор, комментарии;
- открытие ссылок и обсуждений HN в системном браузере;
- тёмная «космическая» палитра портфолио, кнопки без градиентов;
- общая логика (`PulseRepository`, нормализация JSON, форматирование) в `commonMain`.

## Платформы и запуск

Нужен JDK 17+ (проверено на JDK 21). Для Android — Android SDK с платформой 37.

```bash
# desktop: окно приложения (Linux / Windows / macOS)
./gradlew :composeApp:run

# тесты логики и репозитория
./gradlew :composeApp:desktopTest

# Android debug APK
./gradlew :composeApp:assembleDebug
# → composeApp/build/outputs/apk/debug/composeApp-debug.apk

# Linux: app-image с рантаймом и .deb-пакет
./gradlew :composeApp:createDistributable :composeApp:packageDeb
# → composeApp/build/compose/binaries/main/app/Pulse/bin/Pulse
# → composeApp/build/compose/binaries/main/deb/pulse_1.0.0_amd64.deb
```

Windows (PowerShell, JDK 21):

```powershell
.\gradlew.bat :composeApp:desktopTest :composeApp:createDistributable
Compress-Archive -Path composeApp\build\compose\binaries\main\app\Pulse\* `
  -DestinationPath composeApp\build\compose\binaries\main\Pulse-windows-x64.zip
```

Готовый `Pulse.exe` запускается без установленного JDK: рантайм лежит рядом в `runtime/`.

## Где хранятся данные

- Android: `SharedPreferences` (`pulse_hn_kmp`);
- Desktop: `~/.pulse-hn-kmp/`.

Ключи кэша: `pulse.cache.v1:feed:<top|new|best>`, `pulse.cache.v1:story:<id>`.
Закладки: `pulse.bookmarks.v1`.

## Проверки CI

GitHub Actions собирает на Linux тесты, Android APK и `.deb`, а на Windows — тесты и
портативный `Pulse-windows-x64.zip`.

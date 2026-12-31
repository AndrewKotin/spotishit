<!--
Spotishit - an open music player framework.
Copyright (C) 2026 Spotishit contributors. Portions are derived from the
upstream projects listed in NOTICE.md, whose authors retain their copyright.

This file is part of Spotishit and is distributed under the terms of the
GNU Affero General Public License version 3. See LICENSE and NOTICE.md in
the project root. Spotishit is not affiliated with, endorsed by, or
sponsored by any music streaming service.
-->

# Spotishit Desktop (Windows / Cross-Platform)

Десктопная версия музыкального плеер-фреймворка **Spotishit**, построенная на **Kotlin + Compose Multiplatform (Material 3)** с сохранением архитектуры, DSP-пайплайна, Orpheon JS-движка и визуального стиля Android-оригинала.

Лицензия: **GNU Affero General Public License v3.0** ([LICENSE](../LICENSE), [NOTICE.md](../NOTICE.md)).

---

## Ключевые возможности v1

- **Gapless + DJ Crossfade Playback Engine (`core-audio`)**:
  - Двухдековый float-PCM микшер (`DualDeckAudioEngine`: Active + Standby деки) с бесшовной склейкой на уровне сэмплов (sample-accurate gapless).
  - Кроссфейд (0–12 с) с equal-power кривой и опциональным DJ-фильтром 4-го порядка Баттерворта (LPF 20 kHz → 220 Hz на уходящем треке, HPF 1.8 kHz → 20 Hz на входящем) — порт `CrossfadeTiming` и `BiquadFilter` из Android.
  - Декодирование FLAC (`jFLAC`), MP3 (`mp3spi`), OGG Vorbis (`vorbisspi`), WAV/AIFF нативно на JVM + автоматический fallback на **FFmpeg** для AAC/M4A/Opus/ALAC и HTTP/HTTPS-потоков.
- **Студийный аудиопайплайн (`SoundPipeline`)**:
  - 10-полосный параметрический эквалайзер (`31 Hz .. 16 kHz`) с интерактивным графиком АЧХ и 16 встроенными пресетами Spotishit.
  - Психоакустический `BassBoost` (гармоники Чебышёва + punch 150 Hz / mud cut 330 Hz + bass-only ducking).
  - Все **24 сцены эффектов** оригинала (`Slowed + reverb`, `Nightcore`, `8D audio`, `Concert hall`, `Lo-fi`, `Vaporwave`, `Karaoke`, `Speakers in a room`, `Cathedral`, `Warm tape` и др.) + Freeverb ревербератор, компрессор, stereo width, crossfeed, vocal remover и 8D-панорамирование.
  - Измерение и выравнивание громкости **ITU-R BS.1770 (LUFS)** по треку или альбому (`Quiet -18`, `Normal -14`, `Loud -11` LUFS) + мягкий Peak Limiter (ceiling `0.944`).
  - 24-полосный визуализатор спектра (`BeatSpectrumAnalyzer`).
- **Word-Synced Lyrics (`core-lyrics` + `StudioLyricsView`)**:
  - Парсеры **TTML** (пословная синхронизация, дуэтные партии `ttm:agent`, бэк-вокал `ttm:role="x-bg"`), **Enhanced LRC** (`<mm:ss.xx>`), **NetEase YRC**, стандартного **LRC** и обычного текста.
  - Параллельный каскадный резолвер с авто-апгрейдом кэша: локальные `.ttml` → параллельная гонка **LyricsPlus**, **BetterLyrics**, **PaxSenix (Apple Music TTML)**, **NetEase Cloud Music (YRC)**, Orpheon JS-расширений, Spotify native lyrics и **LRCLIB** → локальные `.lrc`/теги.
  - Адаптивный анимированный mesh-фон из палитры обложки (`AdaptiveMeshBackdrop`), отображение переводов, подстройка смещения (`-250 / +250 мс`) и принудительное обновление текста.
- **Система расширений Orpheon JS (`core-extensions`)**:
  - Тот же движок **Mozilla Rhino 1.8.1**, что и в Android-версии.
  - Установка из **GitHub / GitLab / Codeberg URL**, прямого `.zip` или папки с `manifest.json` + `main.js` (с защитой от Zip Slip и лимитом 20 МБ).
  - Строгая проверка `actions` и allowlist хостов `network`, изолированное хранилище `storage.json`, таймауты хуков, декларативные настройки и встроенная **Rhino Debug Console**.
- **Скробблинг и статистика (`core-streaming`, `core-data`, `StatsScreen`)**:
  - **Last.fm** (авторизация через браузер + MD5 подпись) и **ListenBrainz** (user token) с офлайн-очередью и экспоненциальным повтором.
  - Экран **«Статистика»**: KPI-метрики, топ исполнителей, топ треков и недавняя история с фильтрами по периоду (`Всё время`, `30 дней`, `7 дней`, `Сегодня`) для Spotify и локальных файлов.
- **Spotify, Офлайн-загрузки, Библиотека и Очередь (`core-streaming`, `core-data`, `app-desktop`)**:
  - Умный вход в Spotify: авто-поиск `sp_dc` в буфере обмена в 1 клик, поддержка форматов **cURL**, **JSON**, **cookies.txt**, `Cookie:` и сырого токена.
  - Полная пагинация Spotify Liked Songs, создание/переименование/редактирование плейлистов, сохранение очереди и позиции между запусками, офлайн-загрузки `.m4a` с тегами и обложками через FFmpeg.
- **Интеграция с Windows (`platform-windows`)**:
  - Современное тёмное контекстное мини-плеер окно в системном трее (обложка, лайк, перемотка, Play/Pause/Prev/Next, shuffle/repeat, громкость, быстрый переход к тексту и DSP) вместо старого белого меню AWT.
  - Нативный **Windows 10/11 SMTC v2** (чистый JNA WinRT COM): обложка, метаданные, **живая шкала перемотки**, shuffle/repeat и кнопки управления в Quick Settings (`Win+A`), оверлее громкости и на экране блокировки.
  - Интерактивные карточки уведомлений **Windows 11 (`Win+N`)** с обложкой и кнопками `⏮ / ⏯ / ⏭` (единая тихая обновляемая карточка с `AppUserModelID`).
  - Автозапуск вместе с Windows, открытие локальных аудиофайлов прямо из Проводника (`Spotishit.exe track.flac`), глобальные аппаратные медиа-клавиши (`RegisterHotKey`), тёмная шапка окна (DWM).
- **Параллельный мульти-источник и библиотеки (v1.4.0)**:
  - Оркестратор `MultiSourceStreamResolver` с приоритетами: личные медиасерверы (**Jellyfin**, **Subsonic/Navidrome**, **Plex** с автопоиском PMS endpoint) → **Orpheon JS** → параллельная гонка `first valid wins` (или **приоритет Lossless** с ожиданием FLAC до 1,5 с) между **YouTube / YT Music**, **Яндекс Музыкой** (официальный API), **SoundCloud** (только полные треки без превью), **Audius** (320 kbps open API) и **Internet Archive** (строгий CC0/CC BY/CC BY-SA) → резерв **`yt-dlp`** с установкой в 1 клик.
  - Вкладки **«Медиасерверы»** и **«Сервисы»** в «Моей медиатеке» (Jellyfin, Subsonic, Plex, Яндекс Музыка, Deezer, Tidal, Apple Music).
  - Кнопка **«Проверить источники»** с задержкой и статусом каждого провайдера, а также гостевое обогащение обложек, дат релиза и ISRC через Deezer / iTunes / MusicBrainz.
  - **«Моя волна»** с нейроанализом музыки (**Discogs-EffNet ONNX**, 11 моделей ~25 МБ), Camelot-совместимостью переходов, **Winamp `.wsz` скинами** и синхронизацией с **Google Диском**.
- **Дистрибуция и удобство «из коробки» (Блок 6)**:
  - **Автоустановка FFmpeg** в `%LOCALAPPDATA%\SpotishitDesktop\bin\ffmpeg.exe` с прогресс-баром при первом запуске.
  - **Вход в Spotify в 1 клик** через отдельное окно браузера Edge/Chrome/Brave (без ручного DevTools) + fallback через буфер обмена / cURL / JSON / `cookies.txt`.
  - **Автопроверка обновлений** по GitHub Releases (`windows-v*`) с плашкой в топ-баре и списком изменений.
  - Скрипт установщика **Inno Setup** (`windows/installer/spotishit.iss` → `Spotishit-Setup-x64.exe`) с автосборкой и публикацией релизов в GitHub Actions.

---

## Архитектура модулей

```text
windows/
├── core-domain/        # Чистый Kotlin: модели (Track, Playlist, QueueState, AudioPipelineConfig,
│                       #   LyricsDocument, AppSettings), QueueController, порты (интерфейсы)
├── core-audio/         # DualDeckAudioEngine, CrossfadeTiming, DSP (FilterBank, BassBoost,
│                       #   EffectStage, SoundScenes, LoudnessMeter, Limiter), PCM-декодеры
├── core-data/          # SQLite библиотека, LocalMusicScanner, DiskSmartCache, JsonSettingsRepository
├── core-lyrics/        # Парсеры TTML / Enhanced LRC / LRC и каскадный DesktopLyricsResolver
├── core-extensions/    # Orpheon JS runtime (Mozilla Rhino 1.8.1) и DesktopExtensionHost
├── platform-api/       # Кроссплатформенный контракт ОС (DesktopPlatform)
├── platform-windows/   # Реализация для Windows (JNA Win32: трей, медиа-клавиши, DWM, уведомления)
└── app-desktop/        # Compose Multiplatform (Material 3) десктопное приложение
```

Для добавления **Linux** (MPRIS2 / AppIndicator / PipeWire) или **macOS** (`MPNowPlayingInfoCenter` / `NSStatusItem`) достаточно реализовать интерфейс `DesktopPlatform` в отдельном модуле `platform-linux` / `platform-macos` и подключить его в `AppContainer` — бизнес-логика, аудиодвижок и UI не требуют изменений.

---

## Отличия от Android-версии

| Подсистема | Android-версия (`android/`) | Desktop-версия (`windows/`) |
| :--- | :--- | :--- |
| **Плеер и аудиовывод** | Media3 ExoPlayer + `SoundProcessor` (`AudioProcessor`) + standby ExoPlayer | Собственный `DualDeckAudioEngine` (32-bit float PCM микшер) + JVM декодеры (FLAC/MP3/OGG/WAV) + FFmpeg fallback + `JavaSoundAudioSink` |
| **Аудио-DSP** | `SoundProcessor`, 10-band EQ, `BassBoost`, 24 `SoundScenes`, `LoudnessMeter`, Peak Limiter | **Портировано 1:1** на чистый Kotlin/JVM (`core-audio/dsp`), идентичная математика фильтров и пресетов |
| **Расширения** | 3 типа: AIDL APK-плагины, изолированные `.sxt`, Orpheon JS (Rhino 1.8.1) | **Orpheon JS на том же Mozilla Rhino 1.8.1** (полная совместимость скриптов); Android-специфичные APK/AIDL и `.sxt` dex-бандлы не применимы на десктопе (заложен модульный хост для будущих desktop IPC-плагинов) |
| **UI и навигация** | Мобильный и Android TV (10-foot) интерфейс на Jetpack Compose | Десктопный 3-панельный интерфейс на **Compose Multiplatform**: сайдбар, центральная таблица/студия, правая панель Lyrics/Queue, нижний Now Playing бар + полноэкранный режим |
| **Системная интеграция** | Android MediaSession, Foreground Service, Android Auto, Wear OS, Lock Screen live wallpaper | Системный трей Windows, глобальные медиа-клавиши (Win32 `RegisterHotKey`), системные уведомления, нативная тёмная шапка окна (DWM) |
| **Хранилище** | Android SharedPreferences + кэш-файлы | SQLite (WAL mode), атомарный `settings.json` в `%LOCALAPPDATA%\SpotishitDesktop` |
| **Spotishit TV / DJ Voice** | LAN Cast на TV, встроенный ONNX TTS DJ | Запланировано для следующих итераций |

---

## Сборка и запуск

Подробная инструкция по установке зависимостей, запуску, тестированию и сборке установщика (`.msi` / `.exe`) находится в [BUILD.md](BUILD.md).

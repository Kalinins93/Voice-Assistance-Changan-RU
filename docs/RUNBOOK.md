# Changan S202 — установка голосового помощника: runbook

Всё готово локально. На ГУ **ничего не изменено**. Шаги выполняются по порядку,
каждый опасный шаг — только по явной команде «делай».

Каталог: корень репозитория (команды выполняются из `scripts\`).

## Что подготовлено

| Файл | Назначение |
|---|---|
| `build\VoiceAssistant-user.apk` | APK для ГУ (собирается `scripts\build.ps1`): arm64-v8a, без `sharedUserId`, обработчик `VOICE_SEARCH_HANDS_FREE` (кнопка руля), грамматика Vosk по списку команд с откатом на свободное распознавание |
| `model\vosk-model-small-ru-0.22` | RU-модель Vosk, 14 файлов, 91 289 240 B (скачать отдельно, см. `app\libs\README.md`) |
| `connect_hu.ps1` | Находит ГУ (mDNS → скан → `-Hint`) и делает `adb connect`. Ничего не меняет |
| `hu_diag.ps1` | Read-only диагностика (getprop/dumpsys/pm/logcat/df). Ничего не меняет |
| `install_system.ps1` | Установка в `/system/app/ChanganVoice`. Без `-Apply` — только проверки и план |
| `post_install.ps1` | Разрешения, `SYSTEM_ALERT_WINDOW`, заливка модели, тест. Без `-Apply` — план |
| `uninstall_system.ps1` | Откат: удаление каталога из `/system/app`, возврат `/` в ro |

## Гарантии безопасности (вшиты в скрипты)

- `/data/system/packages.xml` **только читается**. Копия делается на устройстве в
  `/data/local/tmp`, оттуда и выгружается. Никаких записей в `/data/system`.
- Перед установкой проверяется: PMS жив (`pm list packages` ≥ 50), `packages.xml`
  ≥ 10 КБ, модель `S202`, `veritymode=disabled`, `uid=0`, место на `/` ≥ 20 МБ.
- Если `/` не переводится в rw — установка **не начинается**.
- Если push/права/md5 упали — аварийная уборка созданного каталога и возврат `/` в ro.
- После установки — ребут и ожидание `sys.boot_completed=1`, затем `pm path` и logcat.
- После ребута печатается размер/md5 `packages.xml` (должен вырасти — это норма).

## Шаг 0. Подключить ГУ

```powershell
cd <корень репозитория>\scripts
powershell -NoProfile -ExecutionPolicy Bypass -File .\connect_hu.ps1
# если не нашло:
powershell -NoProfile -ExecutionPolicy Bypass -File .\connect_hu.ps1 -Scan
powershell -NoProfile -ExecutionPolicy Bypass -File .\connect_hu.ps1 -Hint 10.0.0.5
```

Дальше во всех командах `-Serial <то, что вывел connect_hu>`.

## Шаг 1. Диагностика (read-only, безопасно)

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\hu_diag.ps1 -Serial <IP>:5555
```

## Шаг 2. Проверка установщика (dry-run, безопасно)

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\install_system.ps1 -Serial <IP>:5555
```

Ожидаемо: `[ok]` на всех пунктах, затем план и `режим ПРОВЕРКИ. Ничего не изменено.`

## Шаг 3. Установка (⚠ пишет в `/system`, ребут)

Только после «делай»:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\install_system.ps1 -Serial <IP>:5555 -Apply
```

Что произойдёт: бэкап → remount rw → `mkdir /system/app/ChanganVoice` → push APK →
push `libvosk.so`/`libjnidispatch.so` в `/system/app/ChanganVoice/lib/arm64/` (как у
штатных системных приложений этого ГУ) → `chmod 644 / chown 0:0 / restorecon` →
сверка md5 → sync → remount ro → ребут → `pm path` + logcat.

## Шаг 4. Пост-настройка (разрешения + модель 91 МБ)

Сначала dry-run:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\post_install.ps1 -Serial <IP>:5555
```

Затем применить:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\post_install.ps1 -Serial <IP>:5555 -Apply
```

Делает: `pm grant RECORD_AUDIO/READ_EXTERNAL_STORAGE/WRITE_EXTERNAL_STORAGE`,
`appops set SYSTEM_ALERT_WINDOW allow`, `adb push` модели в `/sdcard/`,
тестовый запуск `VoiceEntryActivity` + проверка окна в `dumpsys`.

## Шаг 5. Проверка на машине

1. Нажать и отпустить кнопку голоса на руле.
2. Если выскочит «Открыть с помощью» — выбрать наше приложение и «Всегда»
   (у Google QSB тоже есть этот фильтр, `priority` на Android 9 не работает).
3. Сказать: «открой настройки», «открой водительское окно», «поставь кондиционер на 25 градусов»,
   «закрой окна».
4. После ответа или ошибки окошко должно исчезнуть сразу.

Запись цепочки:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\hu_diag.ps1 -Serial <IP>:5555 -WatchSeconds 30
```

## Откат

```powershell
# проверка
powershell -NoProfile -ExecutionPolicy Bypass -File .\uninstall_system.ps1 -Serial <IP>:5555
# откат
powershell -NoProfile -ExecutionPolicy Bypass -File .\uninstall_system.ps1 -Serial <IP>:5555 -Apply
```

## Известные ограничения

- **TTS на ГУ нет** (`tts_default_synth=null`) → ответы только текстом в окошке.
- `adb install` блокируется вендором (`VecentekPMS: -118 ... is not auth`) →
  поэтому только `/system/app`.
- Модель лежит в `/sdcard`, ~91 МБ (место есть, `/data` свободно).

## Отдельно: root-демон carctl

`carctl\` — исходники root-демона, который открывает abstract LocalSocket
`changan_carctl` для управления свойствами `car_service` (окна, люк, климат).
Сборка: `carctl\build.ps1` → `carctl\build\classes.dex`. Установка на ГУ в этой
версии скриптов не автоматизирована (требует root и размещения dex/rc/sh в
`/system` или `/data/local/tmp`); без демона `CarControlClient` возвращает
ошибку и помощник использует legacy-трансляции.


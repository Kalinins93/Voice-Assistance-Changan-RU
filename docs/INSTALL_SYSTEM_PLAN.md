# Установка голосового помощника Changan в /system/app

Подготовлено 10.12.2026. **Ничего не выполнено** — все скрипты по умолчанию
работают в режиме проверки (dry-run). Изменения начинаются только с `-Apply`.

---

## Что ставим

| Параметр | Значение |
|---|---|
| APK | `build\VoiceAssistant-user.apk` (собирается `scripts\build.ps1`) |
| Размер / MD5 | см. вывод `scripts\build.ps1` |
| Пакет | `com.changan.voiceassistant` |
| versionName | `1.7-ru-mvp-user` (versionCode 7) |
| Подпись | наш AOSP platform-ключ (с прошивкой **не совпадает**) |
| `sharedUserId` | **нет** (намеренно) |
| ABI | только `arm64-v8a` (`lib/arm64-v8a/libvosk.so`, `libjnidispatch.so`) |
| minSdk / targetSdk | 26 / 28 |
| Куда | `/system/app/ChanganVoice/ChanganVoice.apk` |

Почему не `adb install`: вендорский `VecentekPMS` на `installStage` проверяет
сертификат через `com.vecentek.security.CertificateManager` и отдаёт
`-118 ... is not auth, install failed!` для любого ключа. Обход — размещение в
`/system/app` (так же ставили Google, Alice, Yandex Start).

Почему без `sharedUserId=android.uid.system`: подпись прошивки не наша, пакет с
system-uid не установится/не запустится, а нам системные права не нужны —
оверлей, микрофон и foreground-сервис работают обычному приложению.

---

## Что скрипты делают

### `install_system.ps1` (без `-Apply` — только проверки)

1. Находит ГУ (исключая `emulator-*`), проверяет `ro.product.model = S202`.
2. `adb root` → `id` должен быть `uid=0`.
3. Проверяет `ro.boot.veritymode=disabled`, `ro.boot.verifiedbootstate=orange`.
4. Проверяет APK: существование, MD5, `arm64-v8a`, отсутствие `sharedUserId`.
5. Проверяет свободное место на `/` (нужно ≥ 20 МБ).
6. Проверяет, что `/system/app/ChanganVoice` ещё нет. Сохраняет опись
   `/system/app` в `backup_<stamp>`.
7. Печатает пошаговый план и выходит.

С `-Apply` дополнительно:

8. Бэкап `packages.xml`, `/proc/mounts`, списка `/system/app` в `backup_<stamp>`.
9. Remount `/` в rw (сначала `mount -o rw,remount /`, при отказе —
   `blockdev --setrw <устройство /dev/root>`), проверка по `/proc/mounts`.
10. `mkdir /system/app/ChanganVoice` → `adb push` → `chmod 644` → `chown 0:0`
    → `restorecon -R`.
11. Контрольная сумма после push, `sync`, remount обратно в ro, проверка ro.
12. Перезагрузка ГУ, ожидание `sys.boot_completed=1`.
13. Проверка: `pm path`, `dumpsys package` (versionName), отсутствие ошибок в
    `logcat` по пакету.

### `post_install.ps1` (без `-Apply` — только отчёт)

1. Показывает, что пакет виден, его uid, версию.
2. Проверяет/выдаёт разрешения: `RECORD_AUDIO`, `READ/WRITE_EXTERNAL_STORAGE`,
   `appops SYSTEM_ALERT_WINDOW allow`.
3. Проверяет модель на `/sdcard/vosk-model-small-ru-0.22` (91 МБ, 14 файлов);
   с `-Apply` заливает её, если нет.
4. Показывает, сколько обработчиков у `VOICE_SEARCH_HANDS_FREE` (ожидается 2:
   Google + мы).
5. С `-Apply` делает тестовый запуск `VoiceEntryActivity` и снимает logcat.

### `uninstall_system.ps1` (без `-Apply` — только проверки)

Remount rw → `rm -rf /system/app/ChanganVoice` → `sync` → ro → ребут →
проверка, что пакета нет. Данные приложения (`/data/data/...`) не трогаются,
удаляются отдельно (команда печатается в конце).

---

## Риски и что их снижает

| Риск | Снижение |
|---|---|
| Неудачная запись в `/system` (однажды уже довело до UART) | Пишем только новый каталог, ничего не перезаписываем; при ошибке push — удаляем созданный каталог и возвращаем ro |
| Remount не удался / раздел остался rw | Скрипт проверяет `/proc/mounts` после каждой операции и возвращает ro с предупреждением |
| `/data` смонтирован `errors=panic` | `/data` не пишем вообще; `packages.xml` только читаем |
| Ошибка в APK → бутлуп | Приложение в `/system/app`, но не `priv-app`; `BOOT_COMPLETED`-ресивер только прогревает модель (оверлей не показывает). Откат — `uninstall_system.ps1` |
| Google перехватывает кнопку | На первом нажатии появится диалог «Открыть с помощью» → выбрать наше приложение и «Всегда» |

**Откат:** `uninstall_system.ps1 -Apply` (или вручную: remount rw, `rm -rf
/system/app/ChanganVoice`, remount ro, ребут).

---

## Известные ограничения на этом ГУ (проверено)

1. **TTS-движка нет вообще.** `tts_default_synth=null`, сервисов
   `android.intent.action.TTS_SERVICE` нет. Приложение это переживает
   (`ttsReady=false`, исключения ловятся), но **озвучки не будет** — только
   текст в окошке. Вариант на будущее: зашитые WAV-фразы.
2. Экранная кнопка/виджет штатного WeCarSpeech нас не касаются — работаем по
   кнопке руля.
3. `android:priority` у activity на Android 9 игнорируется, выиграть «по
   приоритету» нельзя — только выбор пользователя в диалоге.
4. adbd работает под root (`adb root` → `uid=0`), remount возможен.

---

## Проверено локально (10.12, эмулятор Android 14)

| Что | Результат |
|---|---|
| Синтаксис всех трёх скриптов (`Parser::ParseFile`) | OK |
| `install_system.ps1` без `-Apply` | проходит шаги 0–5, печатает план, ничего не меняет |
| `uninstall_system.ps1` без `-Apply` | печатает план, ничего не меняет |
| `post_install.ps1` без `-Apply` | отчёт: пакет, разрешения, модель, 2 обработчика кнопки |
| Проверка APK | `classes.dex` в корне, `lib/arm64-v8a/*` на месте, без `sharedUserId`, фильтр кнопки есть |

Проверка модели устройства на эмуляторе обходится флагом `-AllowAnyModel`
(только для тестов; на машине флаг не нужен).

## Порядок запуска (когда дадите разрешение)
```powershell
# 0) ГУ на связи: adb connect <IP>:5555, затем
adb devices -l

# 1) проверка без изменений (из каталога scripts\)
powershell -ExecutionPolicy Bypass -File .\install_system.ps1

# 2) собственно установка (после подтверждения)
powershell -ExecutionPolicy Bypass -File .\install_system.ps1 -Apply

# 3) разрешения + модель + тестовый запуск
powershell -ExecutionPolicy Bypass -File .\post_install.ps1 -Apply

# 4) проверка кнопки: нажать кнопку голоса на руле ~30 с
powershell -ExecutionPolicy Bypass -File .\hu_diag.ps1 -WatchSeconds 30

# откат
powershell -ExecutionPolicy Bypass -File .\uninstall_system.ps1 -Apply
```


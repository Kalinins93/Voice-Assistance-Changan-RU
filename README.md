# Voice Assistance Changan RU

Офлайн-голосовой помощник с русским языком для головных устройств Changan (проверялось на S202,
mek_8q, Android 9). Распознавание речи — локально, на устройстве, через
[Vosk](https://alphacephei.com/vosk/) (`vosk-model-small-ru-0.22`), без интернета и облака.

Помощник не заменяет штатный голосовой стек и не патчит его: это отдельное приложение
`com.changan.voiceassistant`, которое перехватывает кнопку голоса на руле и показывает
результат в маленьком оверлей-окне поверх любого приложения.

## Возможности

| Группа | Примеры команд (свободная русская речь) |
|---|---|
| Окна | «открой окно», «открой все окна», «закрой водительское окно», «опусти передние стёкла», «подними заднее правое» |
| Люк и шторка | «открой люк», «закрой панораму», «приоткрой люк», «открой шторку» |
| Климат | «включи/выключи климат», «сделай теплее/холоднее», «поставь температуру 22», «поставь кондиционер на 25 градусов» (можно словами: «на двадцать пять»), «мне жарко», «обдув сильнее/слабее», «авто режим», «рециркуляция» |
| Медиа | «включи музыку», «пауза», «следующий/предыдущий трек», «включи радио», «громче/тише» |
| Приложения | «открой навигатор», «открой камеру», «настройки», «телефон», «браузер», «ютуб», «климат», «настройки автомобиля» |
| Передача приложению | «в навигаторе построй маршрут домой», «найди …», «в музыке включи relaxing» |
| Служебные | «стоп», «отмена», «замолчи», «помощь», «что ты умеешь» |

Ответы озвучиваются через TTS, если он есть в системе; на S202 TTS-движка нет, поэтому ответы
показываются текстом в оверлее/тосте.

## Как это работает

```
кнопка голоса на руле
        │  com.wt.dual (Dual_CarInputService) шлёт НЕЯВНЫЙ
        │  android.speech.action.VOICE_SEARCH_HANDS_FREE
        ▼
VoiceEntryActivity  (прозрачная, noHistory, сразу finish)
        │
        ▼
VoiceService (foreground service) ──► Vosk Recognizer (модель в /sdcard/vosk-model-small-ru-0.22)
        │                                    │ текст
        │                                    ▼
        │                            CommandRouter
        │                              ├─ CarControlClient → root-демон «changan_carctl» (LocalSocket, `carctl/`)
        │                              ├─ legacy-трансляции в штатные пакеты (fallback)
        │                              └─ запуск приложений / передача им команды
        ▼
OverlayUi (TYPE_APPLICATION_OVERLAY, окошко сверху) ── скрывается сразу после ответа/ошибки
```

- Кнопка руля обрабатывается **активити**, а не только «системным» ресивером: на Android 9
  `android:priority` для activity не учитывается, поэтому если на ГУ есть и Google QSB с тем же
  фильтром, при нажатии может появиться диалог «Открыть с помощью» — выбираем наш помощник.
- `KeyButtonReceiver` дополнительно ловит `BOOT_COMPLETED` (прогрев модели), `MEDIA_BUTTON`,
  `VOICE_COMMAND`, `ASSIST` и стандартные voice-действия. Трансляции Tencent/WeCarSpeech
  (`WECARSPEECH_VFRAMEWORK_BROADCAST`, `wecarspeech.Launch`, `com.incall.action.VOICE_WAKEUP`)
  не слушаются, а фоновые voice-интенты в первые 120 с после загрузки игнорируются — иначе
  оверлей самопроизвольно всплывал при старте ГУ.
- Vosk отдаёт `onResult` на первой паузе, поэтому `VoiceService` копит сегменты и
  частичные гипотезы до 1.2 с тишины и только потом разбирает команду целиком
  («открой водительское окно» больше не обрезается до «открой окно»).
- Реальное управление автомобилем идёт через root-демон с абстрактным сокетом `changan_carctl`
  (порт `CarControlClient`). Если демона нет/он не ответил, остаются legacy-трансляции
  `CAR_CONTROL`/`com.wt.*` (могут не работать на конкретной прошивке).

## Требования

- ГУ: Changan S202, arm64-v8a, Android 9 (API 28), `ro.build.type=user`,
  `ro.boot.veritymode=disabled`, `verifiedbootstate=orange`, adb с `uid=0` (на штатной прошивке
  adb root доступен, SELinux permissive).
- Только для сборки: Windows PowerShell 5.1+/7, Android SDK (`build-tools;33.0.2`,
  `platforms;android-29`), JDK 17, Python (`py`) — только для эмуляторной сборки.
- Для установки: `keys\platform.pk8` и `keys\platform.x509.pem` (ключ платформы AOSP, в
  репозиторий **не входит**). Вендорский `VecentekPMS` блокирует обычный `adb install`
  (`-118 … is not auth`), поэтому приложение кладётся в `/system/app/ChanganVoice`.
- Модель распознавания: `vosk-model-small-ru-0.22` (≈91 МБ) — положить в
  `model\vosk-model-small-ru-0.22` для заливки скриптом.

## Сборка

1. Скачать AAR в `app\libs` (см. `app\libs\README.md`).
2. Положить ключи в `keys\` (или передать `-Key`/`-Cert` или переменные окружения).
3. Собрать APK:

```powershell
cd scripts
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1
```

Результат: `build\VoiceAssistant-user.apk`. Скрипт сам распакует `.so` из AAR, скомпилирует
Java, прогонит `d8`, упакует `classes.dex` в корень APK и `.so` в `lib/arm64-v8a/` (иначе ART и
PackageManager их не увидят), выровняет `zipalign` и подпишет `apksigner`.

Переменные/параметры: `-Sdk`, `-JavaHome`, `-Key`, `-Cert`, `-Manifest` (по умолчанию
`app\AndroidManifest.xml` — user-сборка; `app\AndroidManifest.system.xml` — вариант с
`sharedUserId=android.uid.system`, вендорской подписью не заработает; `app\AndroidManifest.emulator.xml`
— для эмулятора/AVD).

Эмуляторный вариант (проверка UI на x86_64 AVD): `scripts\build_emulator.ps1`.

Root-демон управления автомобилем (`carctl/`): `powershell -NoProfile -ExecutionPolicy Bypass -File .\carctl\build.ps1`
→ `carctl\build\classes.dex`. Демон слушает abstract LocalSocket `changan_carctl`
и проксирует ограниченный набор команд (`window`, `sunroof`, `shade`, `ac`,
`auto`, `recirc`, `fan`, `temp`, `defrost`) в `car_service` через raw binder.
Установка демона в `/system` требует root и в `install_system.ps1` не входит;
без него помощник работает через legacy-трансляции.

## Установка на ГУ

Скрипты лежат в `scripts\`, рассчитаны на adb root и запускаются из PowerShell. Опасные шаги
(`remount /` → rw, запись в `/system/app`, ребут) выполняются **только с ключом `-Apply`**; без
него — проверки и печать плана.

```powershell
# 0. Найти ГУ и подключиться (mDNS → скан → -Hint IP)
powershell -NoProfile -ExecutionPolicy Bypass -File .\connect_hu.ps1

# 1. Read-only диагностика
powershell -NoProfile -ExecutionPolicy Bypass -File .\hu_diag.ps1 -Serial <IP>:5555

# 2. Проверка установщика (dry-run)
powershell -NoProfile -ExecutionPolicy Bypass -File .\install_system.ps1 -Serial <IP>:5555

# 3. Установка в /system/app/ChanganVoice + reboot
powershell -NoProfile -ExecutionPolicy Bypass -File .\install_system.ps1 -Serial <IP>:5555 -Apply

# 4. Разрешения, модель на /sdcard, тестовый запуск (сначала dry-run, потом -Apply)
powershell -NoProfile -ExecutionPolicy Bypass -File .\post_install.ps1 -Serial <IP>:5555
powershell -NoProfile -ExecutionPolicy Bypass -File .\post_install.ps1 -Serial <IP>:5555 -Apply

# 5. Откат
powershell -NoProfile -ExecutionPolicy Bypass -File .\uninstall_system.ps1 -Serial <IP>:5555 -Apply
```

Что делают скрипты и какие встроены предохранители:

- `install_system.ps1 -Apply`: бэкап (снимок `packages.xml` через копию на устройстве, список
  `/system/app`, `getprop`, `mount`), `mount -o rw,remount /`, `adb push` APK, `chmod 644`,
  `chown 0:0`, `restorecon`, сверка md5, `sync`, возврат `/` в `ro`, reboot, ожидание
  `sys.boot_completed=1`, контроль `pm path`/logcat.
- Перед стартом проверяется: модель `S202`, `veritymode=disabled`, `uid=0`, место на `/` ≥ 20 МБ,
  PMS жив (`pm list packages` ≥ 50), `packages.xml` не повреждён, APK содержит `classes.dex` и
  `.so` в `lib/arm64-v8a`, в манифесте нет `sharedUserId` и есть фильтр кнопки руля.
- **`/data/system/packages.xml` никогда не записывается** — только читается; любая запись в него
  на этой прошивке уже приводила к bootloop.
- `post_install.ps1 -Apply`: `pm grant` для `RECORD_AUDIO`/`READ|WRITE_EXTERNAL_STORAGE`,
  `appops set … SYSTEM_ALERT_WINDOW allow`, `adb push` модели в `/sdcard/`, тестовый
  `am start` `VoiceEntryActivity`, проверка окна в `dumpsys`.
- `uninstall_system.ps1 -Apply`: вернуть `/` в rw, удалить `/system/app/ChanganVoice`, ro, reboot;
  `-RemoveData` — удалить ещё `/data/data/com.changan.voiceassistant`.

Подробный план и разбор рисков — `docs/INSTALL_SYSTEM_PLAN.md`, пошаговый сценарий —
`docs/RUNBOOK.md`.

## Известные ограничения

- **TTS отсутствует** на S202 (`tts_default_synth=null`) — ответы только текстом в окошке.
- Модель `small` — точность средняя: сложные формулировки, цифры и имена могут распознаваться
  неуверенно; пользуйтесь короткими фразами.
- Свободное распознавание Vosk может отрезать конец длинной фразы на паузе; с грамматикой
  (`GrammarPhrases`) распознаются только фразы из списка. После паузы текст копится до 1.2 с
  тишины, поэтому ответ приходит с небольшой задержкой.
- Климат принимает числа и цифрами, и словами («25» / «двадцать пять»); вне диапазона 16–32 °C
  команда не меняет температуру.
- Кнопку руля делят с Google QSB — при первом нажатии возможен диалог выбора приложения
  (особенность Android 9: `priority` у activity не работает).
- `adb install` на S202 заблокирован вендором — установка только в `/system/app` с remount `/`.
- Интерфейс полагается на недокументированные пакеты/трансляции Changan/WT/Autopai; на другой
  прошивке клиент `changan_carctl` и legacy-трансляции могут не сработать.

## Структура репозитория

```
app/
  AndroidManifest.xml           user-сборка (по умолчанию)
  AndroidManifest.system.xml    вариант sharedUserId=android.uid.system
  AndroidManifest.emulator.xml  для AVD
  libs/README.md                откуда взять AAR (сами AAR в .gitignore)
  res/…                         ресурсы (layout, drawable, values)
  src/com/changan/voiceassistant/
    VoiceEntryActivity.java     вход с кнопки руля (прозрачный, сразу finish)
    VoiceService.java           foreground-сервис: Vosk, состояние, скрытие оверлея
    KeyButtonReceiver.java      BOOT_COMPLETED/медиа-кнопки/трансляции
    CommandRouter.java          разбор текста и выбор действия
    GrammarPhrases.java         список фраз для варианта с грамматикой
    ActionExecutor.java         запуск приложений, трансляции, передача команд
    CarControlClient.java       клиент LocalSocket «changan_carctl»
    OverlayUi.java              оверлей-окно (WindowManager)
    MainActivity.java           отладочный полноэкранный экран
carctl/
  build.ps1                     сборка classes.dex демона
  carctl_daemon.rc              init-сервис для запуска под root
  carctl_daemon.sh              launcher (app_process)
  src/com/changan/carctl/       CarDaemon, CarBridge, CarCli, CarCtlClient
scripts/                        сборка, установка, откат, диагностика, поиск ГУ
docs/                           план установки и runbook
```

## Лицензия

MIT — см. `LICENSE`.

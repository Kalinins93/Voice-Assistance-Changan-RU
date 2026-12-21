# Сторонние библиотеки (в репозиторий не входят)

Скрипты сборки (`scripts\build.ps1`, `scripts\build_emulator.ps1`) ждут в этой папке два AAR-файла:

| Файл | Откуда взять | Размер |
|---|---|---|
| `vosk-android-0.3.47.aar` | https://repo1.maven.org/maven2/com/alphacephei/vosk-android/0.3.47/vosk-android-0.3.47.aar | 12 297 565 B |
| `jna-5.13.0.aar` | https://repo1.maven.org/maven2/net/java/dev/jna/jna/5.13.0/jna-5.13.0.aar | 517 278 B |

Проверка (PowerShell):

```powershell
cd app\libs
Invoke-WebRequest -OutFile vosk-android-0.3.47.aar https://repo1.maven.org/maven2/com/alphacephei/vosk-android/0.3.47/vosk-android-0.3.47.aar
Invoke-WebRequest -OutFile jna-5.13.0.aar https://repo1.maven.org/maven2/net/java/dev/jna/jna/5.13.0/jna-5.13.0.aar
Get-FileHash *.aar -Algorithm MD5
```

Из AAR скрипт сам достаёт `classes.jar` и `jni/arm64-v8a/libvosk.so` / `libjnidispatch.so`.

Также нужна модель распознавания Vosk: `vosk-model-small-ru-0.22`
(https://alphacephei.com/vosk/models), ~91 МБ, кладётся в `model\vosk-model-small-ru-0.22`
(локально для `post_install.ps1`) и затем копируется на ГУ в `/sdcard/vosk-model-small-ru-0.22`.

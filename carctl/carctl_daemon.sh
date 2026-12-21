#!/system/bin/sh
# Car control daemon for ChanganVoice (root binder bridge to car_service).
# Listens on abstract LocalSocket: changan_carctl
# Log: /data/local/tmp/carctl_daemon.log

LOG=/data/local/tmp/carctl_daemon.log
DEX=/data/local/tmp/carctl.dex
if [ ! -f "$DEX" ]; then
  DEX=/system/bin/carctl.dex
fi
if [ ! -f "$DEX" ]; then
  echo "$(date '+%Y-%m-%d %H:%M:%S') ERROR: carctl.dex not found" >> "$LOG"
  exit 1
fi

echo "$(date '+%Y-%m-%d %H:%M:%S') start dex=$DEX" >> "$LOG"
exec /system/bin/app_process -Djava.class.path="$DEX" /system/bin com.changan.carctl.CarDaemon >>"$LOG" 2>&1
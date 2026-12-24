#!/system/bin/sh
# Run in an authorized Android shell on the device after a reboot.
set -eu
pkg=local.teamsnote
if [ "$(id -u)" != 2000 ]; then
    echo 'An authorized Android shell is required.'
    exit 1
fi
CLASSPATH=$(pm path --user 0 "$pkg" | head -1 | cut -d: -f2)
[ -f "$CLASSPATH" ] || exit 1
export CLASSPATH
engine=local.teamsnote.Engine
running() {
    ps -A -o ARGS | grep -Fxq "app_process /system/bin $engine"
}
if running; then
    echo 'Audio process already present. Check Armed in Callbook.'
    exit 0
fi

# Keep one authorized session per APK. Never switch to a different APK on retry.
# Android and the user can still stop the session. No boot or scheduled launcher.
nohup setsid sh -c '
    exec 9<"$CLASSPATH" || exit 1
    flock -n 0 <&9 || exit 1
    delay=2
    while [ -f "$CLASSPATH" ]; do
        read -r before rest </proc/uptime
        CALLBOOK_PARENT=$$ app_process /system/bin "$1" 9<&- && exit 0
        read -r after rest </proc/uptime
        if [ $((${after%.*} - ${before%.*})) -ge 60 ]; then delay=2; fi
        [ "$delay" -le 16 ] || exit 1
        sleep "$delay"
        delay=$((delay * 2))
    done
' callbook-audio "$engine" </dev/null >/dev/null 2>&1 &
sleep 2
if ! running; then echo 'Audio process did not start. Check audio access.'; exit 1; fi
echo 'Audio process started. Check Armed in Callbook.'

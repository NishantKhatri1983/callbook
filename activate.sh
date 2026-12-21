#!/system/bin/sh
# Run in an authorized Android shell on the device after a reboot.
set -eu
pkg=local.teamsnote
if [ "$(id -u)" != 2000 ]; then
    echo 'An authorized Android shell is required.'
    exit 1
fi
if ps -A -o ARGS | grep -q '^app_process /system/bin local[.]teamsnote[.]Engine$'; then
    echo 'Callbook audio process is present. Check Armed in the library.'
    exit 0
fi
CLASSPATH=$(pm path --user 0 "$pkg" | head -1 | cut -d: -f2)
[ -f "$CLASSPATH" ] || exit 1
export CLASSPATH
nohup app_process /system/bin local.teamsnote.Engine </dev/null >/dev/null 2>&1 &
sleep 2
if ! kill -0 "$!" 2>/dev/null; then echo 'Audio process did not start'; exit 1; fi
echo 'Open Callbook and check that it is armed.'

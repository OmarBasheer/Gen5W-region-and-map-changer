#!/system/bin/sh
# Opens Region Kit, waits, and saves the Android log to this drive. Changes nothing on the unit.
export PATH=/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin
OUT=./gen5w-diagnose
mkdir -p $OUT
echo "$(date '+%Y-%m-%d %H:%M:%S') start" > $OUT/diagnose.log
logcat -c >> $OUT/diagnose.log 2>&1
am start -n com.gen5w.regionkit/.MainActivity >> $OUT/diagnose.log 2>&1
echo "am start exit code $?" >> $OUT/diagnose.log
sleep 30
logcat -d -v time -b main -b system > $OUT/logcat.txt 2>&1
dumpsys activity activities > $OUT/activities.txt 2>&1
ps > $OUT/processes.txt 2>&1
for f in /data/data/com.gen5w.regionkit/files/*-app.log; do
    [ -f "$f" ] && cat "$f" >> $OUT/app.log
done
echo "$(date '+%Y-%m-%d %H:%M:%S') done" >> $OUT/diagnose.log
sync
exit 0

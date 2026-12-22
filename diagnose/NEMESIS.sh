#!/system/bin/sh
# Opens Region Kit, waits, and saves the Android log to this drive. Changes nothing on the unit.
export PATH=/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin
OUT=./gen5w-diagnose
mkdir -p $OUT
echo "$(date '+%Y-%m-%d %H:%M:%S') start" > $OUT/diagnose.log
logcat -c >> $OUT/diagnose.log 2>&1
# Recorded live: this unit logs so much that the buffer loses the start within seconds.
logcat -v time -b main -b system -b events > $OUT/logcat.txt 2>&1 &
LOGPID=$!
am start -n com.gen5w.regionkit/.MainActivity >> $OUT/diagnose.log 2>&1
echo "am start exit code $?" >> $OUT/diagnose.log
sleep 30
kill $LOGPID
dumpsys activity activities > $OUT/activities.txt 2>&1
ps > $OUT/processes.txt 2>&1
for f in /data/data/com.gen5w.regionkit/files/*-app.log; do
    [ -f "$f" ] && cat "$f" >> $OUT/app.log
done
echo "$(date '+%Y-%m-%d %H:%M:%S') done" >> $OUT/diagnose.log
sync
exit 0

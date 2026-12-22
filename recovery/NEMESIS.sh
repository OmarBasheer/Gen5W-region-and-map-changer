#!/system/bin/sh
# Emergency stick: boot stock software next time. LivePatch changes (region, language list) are skipped.
# Maps are not touched. Undo later with: nemesis livepatch safe off
export PATH=/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin
log() { echo "$(date '+%Y-%m-%d %H:%M:%S') $*"; echo "$(date '+%Y-%m-%d %H:%M:%S') $*" >> ./gen5w-recovery.log; }
log "turning LivePatch safe mode on"
/system/xbin/nemesis livepatch safe on >> ./gen5w-recovery.log 2>&1
rc=$?
log "exit code $rc"
sync
exit $rc

#!/system/bin/sh
# Charging current limit, persist.bidhata.chargecap in mA (0 = none).
#
# Uses the kernel's own charge-current limiter (MediaTek "bcct" thermal cooler): the limit is
# written to /proc/driver/thermal/clbcct and the first bcct cooler switched on. No thermal zone
# drives that cooler on this kernel, so it stays as set; the charging driver then charges at
# min(charger current, limit). Charging over a PC's USB port (500 mA) is not affected by 1 A+.
MA=$(getprop persist.bidhata.chargecap)
[ -z "$MA" ] && MA=1000
case "$MA" in *[!0-9]*) exit 1 ;; esac

DEV=
for d in /sys/class/thermal/cooling_device*; do
    [ "$(cat $d/type 2>/dev/null)" = mtk-cl-bcct00 ] && DEV=$d && break
done
[ -n "$DEV" ] && [ -w /proc/driver/thermal/clbcct ] || exit 0

if [ "$MA" -gt 0 ]; then
    echo "0 $MA $MA $MA" > /proc/driver/thermal/clbcct
    echo 1 > $DEV/cur_state
else
    echo 0 > $DEV/cur_state
fi
log -t q5_chargecap "charging current limit: ${MA} mA (0 = none)"

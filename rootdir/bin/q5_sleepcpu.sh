#!/system/bin/sh
# Screen-off CPU cap.
#
# With the display off the MediaTek cpufreq driver pauses DVFS and pins the CPU at 1040 MHz,
# although screen-off playback needs only a fraction of one core. While the screen is off this
# asks the driver for its 598 MHz / one-core operating point (power budget 239 in
# /proc/cpufreq/cpufreq_power_dump; the pinned state is 318 to 509) and lifts the limit again as
# soon as the screen wakes. The two-core point (370) does not hold: with DVFS paused the driver
# goes back to 1040 MHz as soon as the hotplug governor takes the second core down.
# The waits block in the kernel (no polling, no wake lock).
#
# persist.bidhata.sleepcpu=0 turns it off.

LIMIT=/proc/cpufreq/cpufreq_limited_power
BUDGET=239

[ -w $LIMIT ] || exit 0

while true; do
    cat /sys/power/wait_for_fb_sleep >/dev/null || exit 0
    # the driver pins 1040 MHz while it pauses DVFS a moment after the display goes off, and a
    # limit written before that is not applied: wait until it has settled
    sleep 5
    [ "$(getprop persist.bidhata.sleepcpu)" != "0" ] && echo $BUDGET > $LIMIT
    # returns at once if the screen came back during the delay
    cat /sys/power/wait_for_fb_wake >/dev/null || exit 0
    echo 0 > $LIMIT
done

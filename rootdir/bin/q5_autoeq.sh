#!/system/bin/sh
# Apply an AutoEQ profile to JamesDSP (or switch it off).
#
# The Bidhata "Sound" page saves the chosen GraphicEQ line to
# /sdcard/Bidhata/AutoEQ/current.txt and sets bidhata.autoeq.target to
# headset | bluetooth | speaker (or "<output>:off"), then bumps bidhata.autoeq.req.
# JamesDSP keeps one settings file per output; only it and root may write them.

# Also handles the personal boot screen (More -> Boot screen name):
#   bootanim:apply  /sdcard/Bidhata/bootanimation.zip -> /data/system/theme/bootanimation.zip
#   bootanim:reset  remove it, back to the stock animation
# and usbfiles:on/off (Settings -> Storage), see the case below
# and sdcard:dropcache (Settings -> Storage -> SD card tools, speed test)
TARGET=$(getprop bidhata.autoeq.target)
# always report back, also when a request is refused or fails: the launcher sends the next one then
trap 'setprop bidhata.autoeq.done "$(getprop bidhata.autoeq.req)"' EXIT
case "$TARGET" in
    bootanim:apply)
        mkdir -p /data/system/theme
        cp /data/media/0/Bidhata/bootanimation.zip /data/system/theme/bootanimation.zip &&
            chmod 644 /data/system/theme/bootanimation.zip && chmod 755 /data/system/theme
        log -t q5_autoeq "personal boot animation installed"
        setprop bidhata.autoeq.done "$(getprop bidhata.autoeq.req)"
        exit 0 ;;
    btprop:*)
        # Sound page codec choices; only these two settings may be changed this way
        kv=${TARGET#btprop:}; key=${kv%%=*}; val=${kv#*=}
        case "$key=$val" in
            persist.bt.a2dp.codec=auto|persist.bt.a2dp.codec=ldac|persist.bt.a2dp.codec=aac|persist.bt.a2dp.codec=sbc|\
            persist.bt.ldac.quality=abr|persist.bt.ldac.quality=hq|persist.bt.ldac.quality=sq|persist.bt.ldac.quality=mq)
                setprop "$key" "$val"; log -t q5_autoeq "$key -> $val" ;;
            *) log -t q5_autoeq "refused $kv" ;;
        esac
        setprop bidhata.autoeq.done "$(getprop bidhata.autoeq.req)"
        exit 0 ;;
    poweron:*)
        # next scheduled power-on (unix seconds, 0 = none); AlarmManagerService arms it at shutdown
        at=${TARGET#poweron:}
        case "$at" in *[!0-9]*|"") log -t q5_autoeq "refused poweron $at" ;;
            *) setprop persist.bidhata.poweron "$at"; log -t q5_autoeq "power on at $at" ;; esac
        setprop bidhata.autoeq.done "$(getprop bidhata.autoeq.req)"
        exit 0 ;;
    vollimit:*)
        # per-output music volume ceiling, percent (100 = none); AudioService reads it on every change
        kv=${TARGET#vollimit:}; out=${kv%%:*}; pct=${kv#*:}
        case "$out" in wired|bt|speaker) ;; *) out="" ;; esac
        case "$pct" in *[!0-9]*|"") out="" ;; esac
        if [ -n "$out" ] && [ "$pct" -ge 10 ] && [ "$pct" -le 100 ]; then
            setprop persist.bidhata.vlim.$out "$pct"; log -t q5_autoeq "volume limit $out $pct%"
        else
            log -t q5_autoeq "refused vollimit $kv"
        fi
        setprop bidhata.autoeq.done "$(getprop bidhata.autoeq.req)"
        exit 0 ;;
    usbfiles:on|usbfiles:off)
        # Storage page: offer the player's files to a PC on plug-in (on) or charge only (off);
        # the framework reads this on every plug-in (patch 0002)
        v=true; [ "$TARGET" = usbfiles:off ] && v=false
        setprop persist.bidhata.usb_files "$v"; log -t q5_autoeq "usb file transfer by default: $v"
        setprop bidhata.autoeq.done "$(getprop bidhata.autoeq.req)"
        exit 0 ;;
    sdcard:dropcache)
        # SD card speed test: forget cached file data so the read pass really reads the card.
        # No arguments; only the page cache is dropped (1), nothing on disk changes.
        sync
        echo 1 > /proc/sys/vm/drop_caches
        log -t q5_autoeq "page cache dropped for the SD speed test"
        setprop bidhata.autoeq.done "$(getprop bidhata.autoeq.req)"
        exit 0 ;;
    ota:install)
        # one-tap update: the launcher downloaded and checksum-verified this file in its private
        # storage. TWRP runs the script once and stops at the first failure, so a failed install
        # stays in TWRP instead of rebooting into a half-written system.
        Z=/data/data/org.bidhata.launcher/files/update.zip
        if [ -s "$Z" ]; then
            mkdir -p /cache/recovery
            printf 'install %s\nreboot system\n' "$Z" > /cache/recovery/openrecoveryscript
            chmod 0644 /cache/recovery/openrecoveryscript
            sync
            log -t q5_autoeq "update: restarting into TWRP to install $Z"
            setprop bidhata.autoeq.done "$(getprop bidhata.autoeq.req)"
            svc power reboot recovery
        else
            log -t q5_autoeq "update: no downloaded update to install"
        fi
        exit 0 ;;
    bootanim:reset)
        rm -f /data/system/theme/bootanimation.zip
        log -t q5_autoeq "boot animation back to stock"
        setprop bidhata.autoeq.done "$(getprop bidhata.autoeq.req)"
        exit 0 ;;
esac

PKG=james.dsp
PREFS=/data/data/$PKG/shared_prefs
SRC=/data/media/0/Bidhata/AutoEQ/current.txt
TARGET=$(getprop bidhata.autoeq.target)
OUT=${TARGET%%:*}
case "$OUT" in headset|bluetooth|speaker) ;; *) log -t q5_autoeq "bad target '$TARGET'"; exit 1 ;; esac
FILE=$PREFS/$PKG.$OUT.xml

OWNER=$(stat -c %u:%g $PREFS 2>/dev/null)
[ -n "$OWNER" ] || { log -t q5_autoeq "JamesDSP has never run"; exit 1; }
[ -f "$FILE" ] || printf "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n" > "$FILE"

# drop our three keys, then add them back with the new values
sed -i -e '/name="dsp.streq.stringp"/d' -e '/name="dsp.streq.enable"/d' \
       -e '/name="dsp.masterswitch.enable"/d' "$FILE"
if [ "${TARGET#*:}" = "off" ]; then
    sed -i 's#</map>#    <boolean name="dsp.streq.enable" value="false" />\n</map>#' "$FILE"
    log -t q5_autoeq "AutoEQ off for $OUT"
else
    EQ=$(head -n 1 "$SRC" | tr -d '\r&<>"#\\')
    case "$EQ" in GraphicEQ:*) ;; *) log -t q5_autoeq "no GraphicEQ in $SRC"; exit 1 ;; esac
    sed -i "s#</map>#    <boolean name=\"dsp.masterswitch.enable\" value=\"true\" />\n    <boolean name=\"dsp.streq.enable\" value=\"true\" />\n    <string name=\"dsp.streq.stringp\">$EQ</string>\n</map>#" "$FILE"
    log -t q5_autoeq "AutoEQ applied to $OUT"
fi
chown $OWNER "$FILE"
chmod 660 "$FILE"

# JamesDSP caches its settings: restart it so the new curve is loaded right away
am force-stop $PKG
am startservice -n $PKG/.service.HeadsetService >/dev/null 2>&1
setprop bidhata.autoeq.done "$(getprop bidhata.autoeq.req)"

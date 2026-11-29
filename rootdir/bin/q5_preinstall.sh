#!/system/bin/sh
# Install the bundled apps (VLC, Cool Reader, Material Files, Markor, Calculator++,
# F-Droid) as ordinary user apps, so they can be updated or removed like any other app.
# Each APK is remembered once installed, so a ROM update that adds an app installs just that one.

# Every boot: memory and storage tuning for a 1 GB player.
#  - 256 MB compressed swap in RAM (zram): more room before apps are closed
#  - eMMC: deadline scheduler and 512 KB read-ahead (long sequential music files)
if [ -e /sys/block/zram0/disksize ] && ! grep -q zram0 /proc/swaps; then
    echo 268435456 > /sys/block/zram0/disksize && mkswap /dev/block/zram0 >/dev/null && \
        swapon /dev/block/zram0 && log -t q5_tune "zram swap on"
fi
echo deadline > /sys/block/mmcblk0/queue/scheduler 2>/dev/null
echo 512 > /sys/block/mmcblk0/queue/read_ahead_kb 2>/dev/null

# Home key (the left touch key under the screen). LineageOS only lets Home work once its setup
# wizard has finished: the flag is copied from "device provisioned" when the database is first
# made, which after a wipe happens before Android sets that. The launcher's own setup wizard sets
# it when finished or skipped; this stays as a safety net (wizard never finished, older units).
if ! content query --uri content://cmsettings/secure --projection name:value 2>/dev/null | \
        grep -q "name=cm_setup_wizard_completed, value=1"; then
    content insert --uri content://cmsettings/secure \
        --bind name:s:cm_setup_wizard_completed --bind value:s:1 && log -t q5_tune "home key enabled"
fi

# Doze (deep sleep while idle). The image enables it in the framework config; this also covers
# units that only got a live update.
dumpsys deviceidle enable >/dev/null 2>&1

# Charging current limit (Battery page; default from the build), see q5_chargecap.sh
/system/bin/sh /system/bin/q5_chargecap.sh

# FM radio: the audio HAL (mediaserver, group audio) opens /dev/fm to set up the FM I2S path.
# ueventd in the new boot image does this; kept here for units that only got a /system update.
chown system:audio /dev/fm 2>/dev/null

# Screen-off CPU cap (598 MHz, one core while the display is off), see q5_sleepcpu.sh. Started
# here rather than as its own init service so a /system-only update brings it along.
setsid /system/bin/sh /system/bin/q5_sleepcpu.sh </dev/null >/dev/null 2>&1 &

# USB file transfer after a reboot with the cable in: the gadget offers MTP 5 s into boot, but
# Android's MTP server only answers a minute later, and Windows gives up on the device until it
# is replugged. Once the server holds /dev/mtp_usb, replug in software (gadget off and on) so the
# PC asks again. Once per boot, in the background.
G=/sys/class/android_usb/android0
(
    for i in $(seq 1 60); do
        ls -l /proc/$(pidof android.process.media)/fd 2>/dev/null | grep -q mtp_usb && break
        sleep 1
    done
    if grep -q mtp $G/functions && [ "$(cat $G/state)" = CONFIGURED ]; then
        echo 0 > $G/enable; sleep 1; echo 1 > $G/enable
        log -t q5_tune "usb: replugged for the PC (MTP ready)"
    fi
) </dev/null >/dev/null 2>&1 &

MARK=/data/system/q5_preinstall.list
touch "$MARK"

for apk in /system/preinstall/*.apk; do
    [ -f "$apk" ] || continue
    name=${apk##*/}
    grep -qxF "$name" "$MARK" && continue
    log -t q5_preinstall "installing $name"
    if pm install -r "$apk" >/dev/null 2>&1; then
        echo "$name" >> "$MARK"
    else
        log -t q5_preinstall "failed: $name"
    fi
done

KB=rkr.simplekeyboard.inputmethod
# Its look for a 2.8" screen, once: "Material Dark Border" (theme 2) at 85 % height, the values its
# own settings screen writes. Merged into its settings file, which it may already have made.
# Done before switching to it: stopping the keyboard right after the switch can undo the switch.
# Hide it with Back (the right-arrow key under the screen).
PD=/data/data/$KB/shared_prefs
PF=$PD/${KB}_preferences.xml
if pm path $KB >/dev/null 2>&1 && [ -d /data/data/$KB ] && ! grep -qxF "sk:v1" "$MARK"; then
    am force-stop $KB
    own=$(stat -c %u:%g /data/data/$KB)
    mkdir -p $PD
    [ -f $PF ] || printf "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n" > $PF
    sed -i '/name="pref_keyboard_height"/d; /name="pref_keyboard_theme_20140509"/d' $PF
    sed -i 's#</map>#    <float name="pref_keyboard_height" value="0.85" />\
    <string name="pref_keyboard_theme_20140509">2</string>\
</map>#' $PF
    chown -R $own $PD; chmod 771 $PD; chmod 660 $PF
    echo "sk:v1" >> "$MARK"
fi

# F-Droid, once: no background repo updates (it only refreshes when opened and pulled down).
# updateIntervalSeekBarPosition 0 = "never" (its UPDATE_INTERVAL_DISABLED); its default is 3 (daily).
FD=org.fdroid.fdroid
FPD=/data/data/$FD/shared_prefs
FPF=$FPD/${FD}_preferences.xml
if pm path $FD >/dev/null 2>&1 && [ -d /data/data/$FD ] && ! grep -qxF "fdroid:v1" "$MARK"; then
    am force-stop $FD
    own=$(stat -c %u:%g /data/data/$FD)
    mkdir -p $FPD
    [ -f $FPF ] || printf "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n" > $FPF
    sed -i '/name="updateIntervalSeekBarPosition"/d' $FPF
    sed -i 's#</map>#    <int name="updateIntervalSeekBarPosition" value="0" />\
</map>#' $FPF
    chown -R $own $FPD; chmod 771 $FPD; chmod 660 $FPF
    echo "fdroid:v1" >> "$MARK"
fi

# VLC, once: videos in landscape. Its default is "Automatic (sensor)", and the Q5 has no
# accelerometer, so videos would stay portrait. screen_orientation 101 = "Landscape"
# (VLC values: 99 sensor, 102 portrait, 101 landscape, 103 landscape reverse, 98 last locked).
VL=org.videolan.vlc
VPD=/data/data/$VL/shared_prefs
VPF=$VPD/${VL}_preferences.xml
if pm path $VL >/dev/null 2>&1 && [ -d /data/data/$VL ] && ! grep -qxF "vlc:v1" "$MARK"; then
    am force-stop $VL
    own=$(stat -c %u:%g /data/data/$VL)
    mkdir -p $VPD
    [ -f $VPF ] || printf "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n" > $VPF
    sed -i '/name="screen_orientation"/d' $VPF
    sed -i 's#</map>#    <string name="screen_orientation">101</string>\
</map>#' $VPF
    chown -R $own $VPD; chmod 771 $VPD; chmod 660 $VPF
    echo "vlc:v1" >> "$MARK"
fi

# VLC, once: storage access, so the first video opened from Files or the card plays instead of
# stopping at a permission prompt.
if pm path $VL >/dev/null 2>&1 && ! grep -qxF "vlcperm:v1" "$MARK"; then
    pm grant $VL android.permission.READ_EXTERNAL_STORAGE 2>/dev/null
    pm grant $VL android.permission.WRITE_EXTERNAL_STORAGE 2>/dev/null &&
        echo "vlcperm:v1" >> "$MARK"
fi

# Material Files, once: storage access, so folders opened from other apps (FM Radio's saved
# recordings) list straight away instead of showing a permission error first.
MF=me.zhanghai.android.files
if pm path $MF >/dev/null 2>&1 && ! grep -qxF "files:v1" "$MARK"; then
    pm grant $MF android.permission.READ_EXTERNAL_STORAGE 2>/dev/null
    pm grant $MF android.permission.WRITE_EXTERNAL_STORAGE 2>/dev/null &&
        echo "files:v1" >> "$MARK"
fi

# Services with nothing to do on a Wi-Fi music player, once: telephony debug dumps and the
# local backup transport (backup is off). Both stay bound in the background otherwise.
if ! grep -qxF "svc:v1" "$MARK"; then
    pm disable com.android.phone/.TelephonyDebugService >/dev/null 2>&1
    pm disable android/com.android.internal.backup.LocalTransportService >/dev/null 2>&1
    echo "svc:v1" >> "$MARK"
fi

# Voice packs are speech data, not media: keep the media scanner (and the library) out of them.
V=/data/media/0/Bidhata/Voices
if [ -d $V ] && [ ! -f $V/.nomedia ]; then
    touch $V/.nomedia && chown media_rw:media_rw $V/.nomedia
    am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///storage/emulated/0/Bidhata/Voices/.nomedia >/dev/null 2>&1
fi

# Animations at half length, once (Developer options can change them back): screens feel quicker
# on this GPU.
if ! grep -qxF "anim:v1" "$MARK"; then
    settings put global window_animation_scale 0.5
    settings put global transition_animation_scale 0.5
    settings put global animator_duration_scale 0.5
    echo "anim:v1" >> "$MARK"
fi

# Simple Keyboard as the keyboard (0.8 MB, ~7 MB in memory; HeliBoard was ~18 MB). Android learns
# about a freshly installed keyboard a moment after "pm install" returns: wait for it before
# enabling, or the system refuses ("Unknown id").
if pm path $KB >/dev/null 2>&1 && ! grep -qxF "ime:$KB" "$MARK"; then
    for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do
        ime list -a -s 2>/dev/null | grep -q "^$KB/" && break
        sleep 2
    done
    ime enable $KB/.latin.LatinIME >/dev/null && ime set $KB/.latin.LatinIME >/dev/null &&
        echo "ime:$KB" >> "$MARK"
fi

# Cool Reader, once: KOReader-like paper look (plain warm page, dark serif ink, roomy margins),
# "Paperbook" page curl, full HarfBuzz shaping and Bengali / Devanagari fallback fonts
# (light shaping breaks Bengali conjuncts such as ক্ষ, স্ত্র, জ্ঞ).
INI=/data/media/0/.cr3/cr3.ini
crset() {
    if grep -q "^$1=" $INI; then sed -i "s|^$1=.*|$1=$2|" $INI; else echo "$1=$2" >> $INI; fi
}
if pm path org.coolreader >/dev/null 2>&1 && ! grep -qxF "cr3:v3" "$MARK"; then
    mkdir -p /data/media/0/.cr3
    touch $INI
    crset crengine.page.animation 1
    crset font.shaping.mode 2
    crset crengine.font.fallback.faces "Noto Sans Bengali; Noto Sans Devanagari UI; Noto Color Emoji; Noto Serif; Roboto;"
    crset background.image "(NONE)"
    crset background.image.day "(NONE)"
    crset background.color.day "\\\\#F4EFE6"
    crset background.color.default "\\\\#F4EFE6"
    crset font.color.day "\\\\#1E1C1A"
    crset font.color.default "\\\\#1E1C1A"
    crset font.face.default "Noto Serif"
    crset crengine.interline.space 115
    crset crengine.page.margin.left 28
    crset crengine.page.margin.right 28
    crset crengine.page.margin.top 12
    crset crengine.page.margin.bottom 12
    crset crengine.page.header.font.face "Noto Serif"
    crset crengine.page.header.font.color.day "\\\\#6E685E"
    crset crengine.page.header.font.color "\\\\#6E685E"
    crset crengine.page.header.font.size 20
    chown -R media_rw:media_rw /data/media/0/.cr3
    echo "cr3:v3" >> "$MARK"
fi

# Cool Reader shows internal storage as "SD" and the real card as "EXT SD", so books on the card
# are easy to miss. Every boot: the card's Books folder goes into Cool Reader's favourite folders
# (by the card's current id: a format changes it). Only while Cool Reader isn't running.
CRDB=/data/media/0/.cr3/cr3db.sqlite
if [ -f $CRDB ] && ! pidof org.coolreader >/dev/null; then
    for card in /storage/*-*; do
        [ -d "$card" ] || continue
        case "$card" in */emulated*|*/self*) continue;; esac
        dir="$card/Books"
        [ -d "$dir" ] || continue
        n=$(sqlite3 $CRDB "select count(*) from favorite_folders where path='$dir';" 2>/dev/null)
        [ "$n" = 0 ] && sqlite3 $CRDB "insert into favorite_folders (path, position) values ('$dir', (select ifnull(max(position),0)+1 from favorite_folders));"
    done
    # folders of a card that is gone (formatted, swapped) would just be dead links
    for old in $(sqlite3 $CRDB "select path from favorite_folders where path like '/storage/%';" 2>/dev/null); do
        [ -d "$old" ] || sqlite3 $CRDB "delete from favorite_folders where path='$old';"
    done
fi


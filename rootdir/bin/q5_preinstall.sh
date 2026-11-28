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

# HeliBoard as the keyboard. Android learns about a freshly installed keyboard a moment after
# "pm install" returns: wait for it before enabling, or the system refuses ("Unknown id").
KB=helium314.keyboard
if pm path $KB >/dev/null 2>&1 && ! grep -qxF "ime:$KB" "$MARK"; then
    for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do
        ime list -a -s 2>/dev/null | grep -q "^$KB/" && break
        sleep 2
    done
    ime enable $KB/.latin.LatinIME >/dev/null && ime set $KB/.latin.LatinIME >/dev/null &&
        echo "ime:$KB" >> "$MARK"
fi

# HeliBoard's look for a 2.8" screen, once: dark rounded keys, 88 % height and no bottom padding
# (more page stays visible), hide-keyboard key first in the toolbar, swipe down on the toolbar to
# hide (and the hide key pinned to the suggestion bar: one tap), no key clicks. Merged into its settings file, which it may already have made itself
# (it does the moment it becomes the keyboard); our keys are replaced, the rest is left alone.
# Toolbar lists are "KEY:true|KEY:false" (HeliBoard 4201; an unknown KEY crashes it).
PD=/data/data/$KB/shared_prefs
PF=$PD/${KB}_preferences.xml
if pm path $KB >/dev/null 2>&1 && [ -d /data/data/$KB ] && ! grep -qxF "kb:v5" "$MARK"; then
    am force-stop $KB
    own=$(stat -c %u:%g /data/data/$KB)
    mkdir -p $PD
    [ -f $PF ] || printf "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n" > $PF
    for k in theme_auto_day_night theme_colors theme_colors_night theme_style theme_key_borders \
             toolbar_swipe_down_to_hide toolbar_keys pinned_toolbar_keys keyboard_height_scale bottom_padding_scale sound_on; do
        sed -i "/name=\"$k\"/d" $PF
    done
    sed -i 's#</map>#    <boolean name="theme_auto_day_night" value="false" />\
    <string name="theme_colors">dark</string>\
    <string name="theme_colors_night">dark</string>\
    <string name="theme_style">Rounded</string>\
    <boolean name="theme_key_borders" value="true" />\
    <boolean name="toolbar_swipe_down_to_hide" value="true" />\
    <string name="toolbar_keys">HIDE_KEYBOARD:true|UNDO:true|REDO:true|SELECT_ALL:true|COPY:true|PASTE:true|LEFT:true|RIGHT:true|SETTINGS:true</string>\
    <string name="pinned_toolbar_keys">HIDE_KEYBOARD:true</string>\
    <float name="keyboard_height_scale" value="0.88" />\
    <float name="bottom_padding_scale" value="0.0" />\
    <boolean name="sound_on" value="false" />\
</map>#' $PF
    chown -R $own $PD; chmod 771 $PD; chmod 660 $PF
    echo "kb:v5" >> "$MARK"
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
        for dir in "$card/Books"; do
            [ -d "$dir" ] || continue
            n=$(sqlite3 $CRDB "select count(*) from favorite_folders where path='$dir';" 2>/dev/null)
            [ "$n" = 0 ] && sqlite3 $CRDB "insert into favorite_folders (path, position) values ('$dir', (select ifnull(max(position),0)+1 from favorite_folders));"
        done
    done
    # folders of a card that is gone (formatted, swapped) would just be dead links
    for old in $(sqlite3 $CRDB "select path from favorite_folders where path like '/storage/%';" 2>/dev/null); do
        [ -d "$old" ] || sqlite3 $CRDB "delete from favorite_folders where path='$old';"
    done
fi


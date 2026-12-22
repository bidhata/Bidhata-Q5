#!/system/bin/sh
# Read-only Q5 speaker/USB diagnostics. Run while music is playing, with the route under test.
# An OTG DAC occupies the USB port; collect over an existing wireless adb connection
# or run from a local shell with the DAC already connected.
# No logcat, wireless network names, media filenames, USB serials, or partition contents.
printf 'Build: '; getprop ro.bidhata.version
printf 'Headphone jack switch: '; cat /sys/class/switch/h2w/state
printf 'Speaker volume ceiling (percent, blank = 100): '; getprop persist.bidhata.vlim.speaker
printf 'USB automatic routing disabled (null or 0 = enabled): '; settings get secure usb_audio_automatic_routing_disabled
printf '\nMusic stream:\n'; dumpsys audio | sed -n '/^- STREAM_MUSIC:/,/^ *Devices:/{p;}'
printf '\nAudio output threads:\n'; dumpsys media.audio_flinger | grep -E 'Output thread|Standby:|Output device:|Sample rate:'
printf '\nSpeaker amp at I2C 1-0058: '; readlink /sys/bus/i2c/devices/1-0058/driver || echo 'no bound driver'
printf '\nUSB devices (vendor/product only):\n'
for d in /sys/bus/usb/devices/*; do
    [ -r "$d/idVendor" ] && [ -r "$d/idProduct" ] || continue
    printf '%s:%s\n' "$(cat "$d/idVendor")" "$(cat "$d/idProduct")"
done
printf '\nALSA PCM devices:\n'; cat /proc/asound/pcm
printf '\nUSB playback capabilities:\n'
for f in /proc/asound/card*/stream*; do
    [ -r "$f" ] || continue
    grep -E '^(Playback:|Capture:| +Format:| +Channels:| +Rates:)' "$f"
done

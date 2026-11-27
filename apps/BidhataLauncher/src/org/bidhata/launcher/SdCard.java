package org.bidhata.launcher;

import android.content.Context;
import android.os.storage.StorageManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.lang.reflect.InvocationTargetException;
import java.util.List;

/**
 * The SD card as vold sees it. Android 6 keeps volumes, disks and mount/unmount/format behind
 * hidden API (StorageManager.getVolumes, VolumeInfo, DiskInfo), so it is all reflection here,
 * checked against frameworks/base of cm-13.0. Every call can throw; callers show the message.
 */
final class SdCard {

    // VolumeInfo.STATE_* (core/java/android/os/storage/VolumeInfo.java)
    static final int UNMOUNTED = 0, CHECKING = 1, MOUNTED = 2, MOUNTED_RO = 3, FORMATTING = 4,
            EJECTING = 5, UNMOUNTABLE = 6, REMOVED = 7, BAD_REMOVAL = 8;
    private static final int TYPE_PUBLIC = 0;

    final String id;            // "public:179_129"
    final int state;
    final String fsType, fsLabel, fsUuid;
    final String path;          // /storage/<uuid>, what other apps and the media scanner see
    final String internalPath;  // /mnt/media_rw/<uuid>, the vfat mount itself
    final String diskSysPath;   // /sys/devices/.../block/mmcblk1
    final long diskSize;

    private SdCard(Object v) throws ReflectiveOperationException {
        Class<?> k = v.getClass();
        id = (String) k.getField("id").get(v);
        state = k.getField("state").getInt(v);
        fsType = str(k.getField("fsType").get(v));
        fsLabel = str(k.getField("fsLabel").get(v));
        fsUuid = str(k.getField("fsUuid").get(v));
        path = str(k.getField("path").get(v));
        internalPath = str(k.getField("internalPath").get(v));
        Object disk = k.getField("disk").get(v);
        String sys = str(disk.getClass().getField("sysPath").get(disk));
        diskSysPath = sys.startsWith("/sys/") && !sys.contains("..") ? sys : "";
        diskSize = disk.getClass().getField("size").getLong(disk);
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }

    boolean mounted() {
        return state == MOUNTED || state == MOUNTED_RO;
    }

    /** True while vold is still working on the card (checking, formatting, ejecting). */
    boolean busy() {
        return state == CHECKING || state == FORMATTING || state == EJECTING;
    }

    /** The card's mount we may write to: /mnt/media_rw/<uuid> (WRITE_MEDIA_STORAGE gives media_rw). */
    File root() {
        if (!mounted() || internalPath.isEmpty()) return null;
        return new File(internalPath);
    }

    /** First SD card volume (public volume on an SD disk), or null if there is none. */
    static SdCard find(Context c) throws Exception {
        for (Object v : volumes(c)) {
            Class<?> k = v.getClass();
            if (k.getField("type").getInt(v) != TYPE_PUBLIC) continue;
            Object disk = k.getField("disk").get(v);
            if (disk == null || !(Boolean) disk.getClass().getMethod("isSd").invoke(disk)) continue;
            return new SdCard(v);
        }
        return null;
    }

    /** Same volume again (fresh state), or null once it is gone. */
    static SdCard byId(Context c, String id) throws Exception {
        for (Object v : volumes(c)) {
            if (id.equals(v.getClass().getField("id").get(v))) return new SdCard(v);
        }
        return null;
    }

    private static List<?> volumes(Context c) throws Exception {
        StorageManager sm = c.getSystemService(StorageManager.class);
        return (List<?>) call(sm, "getVolumes", null);
    }

    // StorageManager.mount/unmount/format(String volId) -> MountService, which needs
    // MOUNT_UNMOUNT_FILESYSTEMS (mount, unmount) and MOUNT_FORMAT_FILESYSTEMS (format).
    static void mount(Context c, String id) throws Exception { volCall(c, "mount", id); }
    static void unmount(Context c, String id) throws Exception { volCall(c, "unmount", id); }
    static void format(Context c, String id) throws Exception { volCall(c, "format", id); }

    private static void volCall(Context c, String name, String id) throws Exception {
        // the id is only ever one we read from vold, but it never hurts to be sure
        if (id == null || !id.matches("public:[0-9]{1,3}_[0-9]{1,4}")) {
            throw new IllegalArgumentException("unexpected volume id " + id);
        }
        call(c.getSystemService(StorageManager.class), name, id);
    }

    private static Object call(StorageManager sm, String name, String arg) throws Exception {
        try {
            if (arg == null) return StorageManager.class.getMethod(name).invoke(sm);
            return StorageManager.class.getMethod(name, String.class).invoke(sm, arg);
        } catch (InvocationTargetException e) {
            Throwable t = e.getCause();
            if (t instanceof Exception) throw (Exception) t;
            throw e;
        }
    }

    // ---- what the card says about itself (mmc core sysfs attributes, kernel 3.10) ----

    /** One line from a sysfs file under the disk, "" if missing. */
    String sys(String rel) {
        if (diskSysPath.isEmpty()) return "";
        try (BufferedReader r = new BufferedReader(new FileReader(new File(diskSysPath, rel)))) {
            String s = r.readLine();
            return s == null ? "" : s.trim();
        } catch (Exception e) {
            return "";
        }
    }

    /** Maker from the CID manufacturer id. The first four are vold's own table (Disk.cpp). */
    static String maker(String manfid) {
        long m;
        try {
            m = Long.parseLong(manfid.replace("0x", ""), 16);
        } catch (NumberFormatException e) {
            return null;
        }
        switch ((int) m) {
            case 0x03: return "SanDisk";
            case 0x1b: return "Samsung";
            case 0x28: return "Lexar";
            case 0x74: return "Transcend";
            case 0x02: return "Toshiba / Kioxia";
            case 0x41: return "Kingston";
            default: return null;
        }
    }

    /** OEM id is two ASCII characters packed in a hex number ("0x5344" = "SD"). */
    static String oem(String oemid) {
        try {
            int v = Integer.parseInt(oemid.replace("0x", ""), 16);
            char a = (char) ((v >> 8) & 0xff), b = (char) (v & 0xff);
            if (a >= 0x20 && a < 0x7f && b >= 0x20 && b < 0x7f) return "" + a + b;
        } catch (NumberFormatException e) {
            // fall through
        }
        return oemid;
    }

    /** SDSC / SDHC / SDXC from the CSD structure version and the size. */
    String kind() {
        String csd = sys("device/csd");
        if (csd.length() < 1) return "";
        int structure = Character.digit(csd.charAt(0), 16) >> 2;
        if (structure == 0) return "SDSC";
        return diskSize > 32L * 1024 * 1024 * 1024 ? "SDXC" : "SDHC";
    }

    /** Bytes the block layer may discard in one go; 0 means the card/driver can't discard. */
    long discardMax() {
        try {
            return Long.parseLong(sys("queue/discard_max_bytes"));
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}

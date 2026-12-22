package org.bidhata.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.hardware.input.InputManager;
import android.view.InputDevice;
import android.view.Surface;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Toast;

/** Android 6 applies this offset in raw touch coordinates, before scaling to the display.
 * Change only the Q5's built-in touchscreen in its native portrait orientation. */
final class TouchOffset {
    private static final int[] OFFSETS = {-24, -16, -8, -4, 0, 4, 8, 16, 24};

    static void addRow(final Activity a, LinearLayout col) {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null || !"mtk-tpd".equals(d.getName()) || d.isVirtual()
                    || !d.supportsSource(InputDevice.SOURCE_TOUCHSCREEN)) continue;
            final String descriptor = d.getDescriptor();
            col.addView(Rows.row(a, a.getString(R.string.touch_offset),
                    a.getString(R.string.touch_offset_hint), new View.OnClickListener() {
                        @Override public void onClick(View v) { choose(a, descriptor); }
                    }));
            break;
        }
    }

    private static void choose(final Activity a, final String descriptor) {
        // Hidden platform API; the launcher also compiles against the public SDK in CI.
        final InputManager im = (InputManager) a.getSystemService(Context.INPUT_SERVICE);
        try {
            final Class<?> type = Class.forName("android.hardware.input.TouchCalibration");
            Object current = InputManager.class.getMethod("getTouchCalibration", String.class, int.class)
                    .invoke(im, descriptor, Surface.ROTATION_0);
            final float[] m = (float[]) type.getMethod("getAffineTransform").invoke(current);
            String[] names = new String[OFFSETS.length];
            int selected = -1;
            for (int i = 0; i < names.length; i++) {
                int n = OFFSETS[i];
                names[i] = n == 0 ? a.getString(R.string.touch_default)
                        : a.getString(n < 0 ? R.string.touch_up : R.string.touch_down, Math.abs(n));
                if (m[5] == n) selected = i;
            }
            new AlertDialog.Builder(a, R.style.Theme_Bidhata_Dialog).setTitle(R.string.touch_offset)
                    .setSingleChoiceItems(names, selected, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        try {
                            Object next = type.getConstructor(float.class, float.class, float.class,
                                    float.class, float.class, float.class).newInstance(
                                    m[0], m[1], m[2], m[3], m[4], (float) OFFSETS[which]);
                            InputManager.class.getMethod("setTouchCalibration", String.class, int.class, type)
                                    .invoke(im, descriptor, Surface.ROTATION_0, next);
                        } catch (ReflectiveOperationException e) { failed(a, e); }
                        dialog.dismiss();
                    }
                }).setNegativeButton(android.R.string.cancel, null).show();
        } catch (ReflectiveOperationException e) { failed(a, e); }
    }

    private static void failed(Activity a, Exception e) {
        android.util.Log.w("BidhataDisplay", "Touch calibration unavailable", e);
        Toast.makeText(a, R.string.touch_failed, Toast.LENGTH_SHORT).show();
    }
}

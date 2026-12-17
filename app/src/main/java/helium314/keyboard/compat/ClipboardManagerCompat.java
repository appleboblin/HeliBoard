// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.compat;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.os.Build;
import android.os.PersistableBundle;

public class ClipboardManagerCompat {

    private static final String EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE";

    public static void clearPrimaryClip(ClipboardManager cm) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                cm.clearPrimaryClip();
            } catch (Exception e) {
                // workaround for system-caused crash in https://github.com/HeliBorg/HeliBoard/issues/203
                cm.setPrimaryClip(ClipData.newPlainText("", ""));
            }
        } else {
            cm.setPrimaryClip(ClipData.newPlainText("", ""));
        }
    }

    public static Long getClipTimestamp(ClipData cd) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            final long timestamp = cd.getDescription().getTimestamp();
            if (timestamp > 0) // timestamp is 0 if not set
                return timestamp;
        }
        return System.currentTimeMillis();
    }

    /**
     * True when the copying app marked the clip as sensitive with the
     * {@code android.content.extra.IS_SENSITIVE} extra (the key behind
     * {@code ClipDescription.EXTRA_IS_SENSITIVE} on API 33+). The key is read by its string
     * on every API level, because apps set it on older versions too.
     */
    public static boolean isClipSensitive(final ClipDescription cd) {
        if (cd == null) return false;
        final PersistableBundle extras;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            extras = cd.getExtras();
        } else {
            extras = getExtrasCompat(cd);
        }
        return extras != null && extras.getBoolean(EXTRA_IS_SENSITIVE, false);
    }

    /**
     * Marks a clip as sensitive with {@code android.content.extra.IS_SENSITIVE}. Returns false
     * before API 24, where {@link ClipDescription} has no extras.
     */
    public static boolean markClipSensitive(final ClipData clip) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        final ClipDescription description = clip.getDescription();
        final PersistableBundle oldExtras = description.getExtras();
        final PersistableBundle extras = oldExtras == null
                ? new PersistableBundle() : new PersistableBundle(oldExtras);
        extras.putBoolean(EXTRA_IS_SENSITIVE, true);
        description.setExtras(extras);
        return true;
    }

    private static PersistableBundle getExtrasCompat(final ClipDescription cd) {
        try {
            final Object extras = ClipDescription.class.getMethod("getExtras").invoke(cd);
            return extras instanceof PersistableBundle ? (PersistableBundle) extras : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}

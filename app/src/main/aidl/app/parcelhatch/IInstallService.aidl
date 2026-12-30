package app.parcelhatch;

import android.os.ParcelFileDescriptor;
import app.parcelhatch.IInstallProgress;

/**
 * The one operation the shell UserService exposes (spec §10): install these
 * staged bytes with the resolved flags. No general command execution.
 */
interface IInstallService {

    /** Reserved destroy transaction defined by the Shevery/Shizuku server. */
    void destroy() = 16777114;

    /**
     * Stream [size] APK bytes from [apk] into a pm install session,
     * reporting streamed bytes on [progress] (may be null).
     * Returns "SUCCESS\n<raw pm output>" or "FAILURE\n<raw pm output>".
     */
    String install(in ParcelFileDescriptor apk, long size, IInstallProgress progress) = 1;

    /** UID the service runs as; Gate 0 expects 2000 (shell). */
    int uid() = 2;
}

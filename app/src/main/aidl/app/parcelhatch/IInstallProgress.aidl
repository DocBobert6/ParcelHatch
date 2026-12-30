package app.parcelhatch;

/** Streamed-byte progress from the shell UserService back to the sheet. */
oneway interface IInstallProgress {
    void onProgress(long writtenBytes, long totalBytes) = 1;
}

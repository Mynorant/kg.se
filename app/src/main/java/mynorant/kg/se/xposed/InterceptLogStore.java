package mynorant.kg.se.xposed;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Rolling local intercept log store under the host app's private files directory.
 */
public final class InterceptLogStore {

    private static final String TAG = "KgSeLogStore";
    private static final String LOG_FILE_NAME = "kg_se_intercept.log";
    private static final String EPOCH_FILE_NAME = "kg_se_log_epoch.txt";
    private static final int MAX_FILE_BYTES = 256 * 1024;
    private static final int TRIM_KEEP_BYTES = 192 * 1024;
    private static final int MAX_PENDING_LINES = 120;

    private final List<String> mPendingLines = new ArrayList<>();
    private File mLogFile;
    private File mEpochFile;
    private long mLastClearedEpoch = 0L;
    private boolean mInitialized = false;

    public synchronized void init(@NonNull Context context) {
        if (mInitialized && mLogFile != null) {
            return;
        }
        File filesDir = context.getFilesDir();
        mLogFile = new File(filesDir, LOG_FILE_NAME);
        mEpochFile = new File(filesDir, EPOCH_FILE_NAME);
        mLastClearedEpoch = readEpochFromDisk();
        mInitialized = true;
        if (!mPendingLines.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String line : mPendingLines) {
                sb.append(line);
            }
            mPendingLines.clear();
            appendRawLocked(sb.toString());
        }
    }

    public synchronized void append(@NonNull String tag, @NonNull String message) {
        String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
        String line = "[" + ts + "] [" + tag + "] " + message.replace('\r', ' ').replace('\n', ' ') + '\n';
        if (!mInitialized || mLogFile == null) {
            if (mPendingLines.size() >= MAX_PENDING_LINES) {
                mPendingLines.remove(0);
            }
            mPendingLines.add(line);
            return;
        }
        appendRawLocked(line);
    }

    public synchronized void syncClearedEpoch(long remoteEpoch) {
        if (remoteEpoch > mLastClearedEpoch) {
            clear(remoteEpoch);
        }
    }

    public synchronized void clear(long newEpoch) {
        if (newEpoch > mLastClearedEpoch) {
            mLastClearedEpoch = newEpoch;
            writeEpochToDisk(mLastClearedEpoch);
        }
        mPendingLines.clear();
        if (mLogFile != null && mLogFile.exists()) {
            try {
                if (!mLogFile.delete()) {
                    try (FileOutputStream fos = new FileOutputStream(mLogFile, false)) {
                        fos.flush();
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "Failed to clear log file", t);
            }
        }
    }

    @NonNull
    public synchronized String readAll() {
        StringBuilder sb = new StringBuilder();
        if (mLogFile != null && mLogFile.exists() && mLogFile.length() > 0L) {
            long len = mLogFile.length();
            int toRead = (int) Math.min(len, (long) MAX_FILE_BYTES);
            try (RandomAccessFile raf = new RandomAccessFile(mLogFile, "r")) {
                if (len > toRead) {
                    raf.seek(len - toRead);
                }
                byte[] buf = new byte[toRead];
                raf.readFully(buf);
                String text = new String(buf, StandardCharsets.UTF_8);
                if (len > toRead) {
                    int nl = text.indexOf('\n');
                    if (nl >= 0 && nl + 1 < text.length()) {
                        text = text.substring(nl + 1);
                    }
                }
                sb.append(text);
            } catch (Throwable t) {
                Log.w(TAG, "Failed to read log file", t);
            }
        }
        for (String pending : mPendingLines) {
            sb.append(pending);
        }
        return sb.toString();
    }

    private void appendRawLocked(@NonNull String text) {
        if (mLogFile == null || text.isEmpty()) {
            return;
        }
        try {
            File parent = mLogFile.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try (FileOutputStream fos = new FileOutputStream(mLogFile, true)) {
                fos.write(text.getBytes(StandardCharsets.UTF_8));
                fos.flush();
            }
            if (mLogFile.length() > MAX_FILE_BYTES) {
                trimFileLocked();
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to append intercept log", t);
        }
    }

    private void trimFileLocked() {
        if (mLogFile == null || !mLogFile.exists()) {
            return;
        }
        long len = mLogFile.length();
        if (len <= TRIM_KEEP_BYTES) {
            return;
        }
        int keep = (int) Math.min(len, (long) TRIM_KEEP_BYTES);
        try (RandomAccessFile raf = new RandomAccessFile(mLogFile, "r")) {
            raf.seek(len - keep);
            byte[] buf = new byte[keep];
            raf.readFully(buf);
            String tail = new String(buf, StandardCharsets.UTF_8);
            int nl = tail.indexOf('\n');
            if (nl >= 0 && nl + 1 < tail.length()) {
                tail = tail.substring(nl + 1);
            }
            try (FileOutputStream fos = new FileOutputStream(mLogFile, false)) {
                fos.write(tail.getBytes(StandardCharsets.UTF_8));
                fos.flush();
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to trim log file", t);
        }
    }

    private long readEpochFromDisk() {
        if (mEpochFile == null || !mEpochFile.exists()) {
            return 0L;
        }
        try (FileInputStream fis = new FileInputStream(mEpochFile)) {
            byte[] bytes = fis.readAllBytes();
            String s = new String(bytes, StandardCharsets.UTF_8).trim();
            return s.isEmpty() ? 0L : Long.parseLong(s);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private void writeEpochToDisk(long epoch) {
        if (mEpochFile == null) {
            return;
        }
        try {
            File parent = mEpochFile.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try (FileOutputStream fos = new FileOutputStream(mEpochFile, false)) {
                fos.write(Long.toString(epoch).getBytes(StandardCharsets.UTF_8));
                fos.flush();
            }
        } catch (Throwable ignored) {
        }
    }
}

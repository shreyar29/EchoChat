package com.echochat;

import java.nio.file.Path;
import java.text.DecimalFormat;

/**
 * Pure-Java helper utilities and limits for server-relayed chunked file transfer.
 *
 * <p>Files are streamed through the central server using Base64-encoded chunks
 * ({@code FILE_OFFER} -&gt; {@code FILE_RESP} -&gt; {@code FILE_CHUNK}* -&gt; {@code FILE_END}),
 * so transfers work reliably across NATs, firewalls, and multiple clients on localhost
 * without opening extra listening ports.</p>
 */
public final class FileTransfer {
    public static final int CHUNK_SIZE_BYTES = 16 * 1024;
    public static final long MAX_FILE_SIZE_BYTES = 25L * 1024 * 1024; // 25 MB

    private FileTransfer() {
    }

    /**
     * Strips directory paths and replaces unsafe characters to prevent path traversal
     * attacks when saving incoming files.
     */
    public static String sanitizeFileName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return "file.bin";
        }
        String normalized = rawName.replace('\\', '/');
        String baseName = Path.of(normalized.substring(normalized.lastIndexOf('/') + 1))
                .getFileName()
                .toString()
                .trim();
        String cleaned = baseName.replaceAll("[^A-Za-z0-9._ -]", "_");
        while (cleaned.contains("..")) {
            cleaned = cleaned.replace("..", "_");
        }
        if (cleaned.isEmpty() || cleaned.equals(".")) {
            return "file.bin";
        }
        return cleaned;
    }

    public static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        DecimalFormat df = new DecimalFormat("0.#");
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return df.format(kb) + " KB";
        }
        double mb = kb / 1024.0;
        return df.format(mb) + " MB";
    }
}

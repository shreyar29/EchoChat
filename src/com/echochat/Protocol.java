package com.echochat;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * Shared wire-protocol constants and encoding helpers for EchoChat.
 *
 * <p>Messages are single-line, pipe-delimited ({@code |}) frames. Free-form text
 * (passwords, chat messages, filenames, system notices) and binary file chunks
 * are Base64-encoded so frames can safely carry arbitrary Unicode characters,
 * punctuation, colons, commas, pipes, and newlines without delimiter injection.</p>
 */
public final class Protocol {
    public static final String DEFAULT_HOST = "localhost";
    public static final int DEFAULT_PORT = 12345;
    public static final String GLOBAL_ROOM = "#All";
    public static final String SEP = "|";

    // Authentication frames
    public static final String CMD_AUTH = "AUTH";
    public static final String ACTION_LOGIN = "LOGIN";
    public static final String ACTION_REGISTER = "REGISTER";
    public static final String RESP_AUTH_OK = "AUTH_OK";
    public static final String RESP_AUTH_ERR = "AUTH_ERR";

    // Session & presence frames
    public static final String CMD_USERS = "USERS";
    public static final String CMD_SYS = "SYS";
    public static final String CMD_MSG = "MSG";
    public static final String CMD_TYPING = "TYPING";
    public static final String CMD_LOGOUT = "LOGOUT";

    // Server-relayed file transfer frames
    public static final String CMD_FILE_OFFER = "FILE_OFFER";
    public static final String CMD_FILE_RESP = "FILE_RESP";
    public static final String CMD_FILE_CHUNK = "FILE_CHUNK";
    public static final String CMD_FILE_END = "FILE_END";
    public static final String FILE_ACCEPT = "ACCEPT";
    public static final String FILE_REJECT = "REJECT";

    // Validation rules
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{3,24}$");

    private Protocol() {
    }

    public static String encode(String value) {
        if (value == null) {
            return "";
        }
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    public static String decode(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return "";
        }
        return new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
    }

    public static String encodeBytes(byte[] data, int length) {
        byte[] slice = (length == data.length) ? data : java.util.Arrays.copyOf(data, length);
        return Base64.getEncoder().encodeToString(slice);
    }

    public static byte[] decodeBytes(String encoded) {
        return Base64.getDecoder().decode(encoded);
    }

    public static boolean isValidUsername(String username) {
        return username != null && USERNAME_PATTERN.matcher(username).matches();
    }

    public static String[] splitFrame(String line, int maxParts) {
        return line.split(Pattern.quote(SEP), maxParts);
    }

    public static String join(String... parts) {
        return String.join(SEP, parts);
    }

    public static String conversationKey(String target, String sender, String selfUsername) {
        if (GLOBAL_ROOM.equals(target)) {
            return GLOBAL_ROOM;
        }
        return selfUsername.equals(sender) ? target : sender;
    }
}

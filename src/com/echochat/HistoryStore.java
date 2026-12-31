package com.echochat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Persists recent chat messages to a local append-only log file and replays
 * relevant history ({@code #All} and direct messages involving the user) on login.
 */
public class HistoryStore {
    private static final int MAX_CACHED_MESSAGES = 300;

    private final Path logPath;
    private final Deque<ChatMessage> recentMessages = new ArrayDeque<>();
    private long nextId = 1;

    public HistoryStore(Path logPath) {
        this.logPath = logPath;
        load();
    }

    public synchronized ChatMessage append(String target, String sender, String timestamp, String textB64) {
        ChatMessage msg = new ChatMessage(nextId++, target, sender, timestamp, textB64);
        recentMessages.addLast(msg);
        while (recentMessages.size() > MAX_CACHED_MESSAGES) {
            recentMessages.removeFirst();
        }
        try {
            Path parent = logPath.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(
                    logPath,
                    msg.toWireFrame() + System.lineSeparator(),
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println("[WARN] Failed to persist chat history: " + e.getMessage());
        }
        return msg;
    }

    public synchronized List<ChatMessage> getHistoryFor(String username, int limit) {
        List<ChatMessage> matches = new ArrayList<>();
        for (ChatMessage msg : recentMessages) {
            if (Protocol.GLOBAL_ROOM.equals(msg.target)
                    || username.equals(msg.target)
                    || username.equals(msg.sender)) {
                matches.add(msg);
            }
        }
        if (matches.size() <= limit) {
            return matches;
        }
        return new ArrayList<>(matches.subList(matches.size() - limit, matches.size()));
    }

    private void load() {
        if (!Files.exists(logPath)) {
            return;
        }
        try {
            List<String> lines = Files.readAllLines(logPath, StandardCharsets.UTF_8);
            for (String line : lines) {
                if (line.isBlank()) {
                    continue;
                }
                String[] parts = Protocol.splitFrame(line, 6);
                if (parts.length == 6 && Protocol.CMD_MSG.equals(parts[0])) {
                    try {
                        long id = Long.parseLong(parts[1]);
                        ChatMessage msg = new ChatMessage(id, parts[2], parts[3], parts[4], parts[5]);
                        recentMessages.addLast(msg);
                        if (id >= nextId) {
                            nextId = id + 1;
                        }
                        while (recentMessages.size() > MAX_CACHED_MESSAGES) {
                            recentMessages.removeFirst();
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        } catch (IOException e) {
            System.err.println("[WARN] Failed to load chat history from " + logPath + ": " + e.getMessage());
        }
    }

    public static final class ChatMessage {
        public final long id;
        public final String target;
        public final String sender;
        public final String timestamp;
        public final String textB64;

        public ChatMessage(long id, String target, String sender, String timestamp, String textB64) {
            this.id = id;
            this.target = target;
            this.sender = sender;
            this.timestamp = timestamp;
            this.textB64 = textB64;
        }

        public String toWireFrame() {
            return Protocol.join(Protocol.CMD_MSG, String.valueOf(id), target, sender, timestamp, textB64);
        }
    }
}

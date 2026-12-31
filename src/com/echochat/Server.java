package com.echochat;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * EchoChat TCP Server — pure Java multi-client chat and file-relay server.
 *
 * <p>Features:</p>
 * <ul>
 *   <li>Server-side authentication with salted PBKDF2 password hashing ({@link UserStore})</li>
 *   <li>Duplicate active session rejection and thread-safe {@link ConcurrentHashMap} registry</li>
 *   <li>Thread pool execution via {@link ExecutorService} with graceful shutdown hook</li>
 *   <li>Group chat ({@code #All}), direct messaging, timestamps, typing indicators</li>
 *   <li>Persistent message history replay ({@link HistoryStore})</li>
 *   <li>Validated server-relayed chunked file transfers</li>
 * </ul>
 *
 * <p>Usage: {@code java -cp bin com.echochat.Server [port]}</p>
 */
public class Server {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");
    private static final int HISTORY_REPLAY_LIMIT = 100;

    private final int port;
    private final UserStore userStore;
    private final HistoryStore historyStore;
    private final ConcurrentHashMap<String, ClientHandler> activeClients = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TransferSession> activeTransfers = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newCachedThreadPool();

    private volatile boolean running = true;
    private ServerSocket serverSocket;

    public Server(int port, Path usersPath, Path historyPath) {
        this.port = port;
        this.userStore = new UserStore(usersPath);
        this.historyStore = new HistoryStore(historyPath);
    }

    public void start() {
        Runtime.getRuntime().addShutdownHook(new Thread(this::stop, "echochat-shutdown"));
        try (ServerSocket ss = new ServerSocket(port)) {
            this.serverSocket = ss;
            log("EchoChat server listening on port " + port + "...");
            while (running) {
                try {
                    Socket socket = ss.accept();
                    executor.submit(new ClientHandler(socket, this));
                } catch (IOException e) {
                    if (running) {
                        log("[ERROR] Accept failed: " + e.getMessage());
                    }
                }
            }
        } catch (IOException e) {
            log("[ERROR] Could not start server on port " + port + ": " + e.getMessage());
        } finally {
            stop();
        }
    }

    public void stop() {
        running = false;
        if (serverSocket != null && !serverSocket.isClosed()) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
        }
        for (ClientHandler handler : activeClients.values()) {
            handler.closeSilently();
        }
        activeClients.clear();
        activeTransfers.clear();
        executor.shutdownNow();
    }

    public UserStore.AuthResult authenticate(String action, String username, String password) {
        if (Protocol.ACTION_REGISTER.equals(action)) {
            return userStore.register(username, password);
        }
        if (Protocol.ACTION_LOGIN.equals(action)) {
            return userStore.authenticate(username, password);
        }
        return UserStore.AuthResult.failure("Unknown auth action.");
    }

    public boolean registerActiveClient(String username, ClientHandler handler) {
        return activeClients.putIfAbsent(username, handler) == null;
    }

    public void announceClientJoined(String username) {
        log(username + " joined. (online: " + activeClients.size() + ")");
        broadcastUserList();
        broadcastSystem(username + " joined the chat.");
    }

    public void removeActiveClient(String username, ClientHandler handler) {
        if (username != null && activeClients.remove(username, handler)) {
            activeTransfers.entrySet().removeIf(e ->
                    e.getValue().sender.equals(username) || e.getValue().recipient.equals(username));
            log(username + " disconnected. (online: " + activeClients.size() + ")");
            broadcastUserList();
            broadcastSystem(username + " left the chat.");
        }
    }

    public void replayHistory(ClientHandler handler, String username) {
        List<HistoryStore.ChatMessage> history = historyStore.getHistoryFor(username, HISTORY_REPLAY_LIMIT);
        for (HistoryStore.ChatMessage msg : history) {
            handler.sendFrame(msg.toWireFrame());
        }
    }

    public void routeMessage(String sender, String target, String textB64) {
        String timestamp = now();
        if (Protocol.GLOBAL_ROOM.equals(target)) {
            HistoryStore.ChatMessage msg = historyStore.append(Protocol.GLOBAL_ROOM, sender, timestamp, textB64);
            broadcast(msg.toWireFrame());
            return;
        }

        ClientHandler recipientHandler = activeClients.get(target);
        ClientHandler senderHandler = activeClients.get(sender);
        if (recipientHandler == null) {
            if (senderHandler != null) {
                senderHandler.sendFrame(Protocol.join(
                        Protocol.CMD_SYS,
                        timestamp,
                        Protocol.encode(target + " is not online.")));
            }
            return;
        }

        HistoryStore.ChatMessage msg = historyStore.append(target, sender, timestamp, textB64);
        String frame = msg.toWireFrame();
        recipientHandler.sendFrame(frame);
        if (senderHandler != null && !sender.equals(target)) {
            senderHandler.sendFrame(frame);
        }
    }

    public void routeTyping(String sender, String target, boolean isTyping) {
        String frame = Protocol.join(Protocol.CMD_TYPING, target, sender, String.valueOf(isTyping));
        if (Protocol.GLOBAL_ROOM.equals(target)) {
            for (ClientHandler handler : activeClients.values()) {
                if (!sender.equals(handler.getUsername())) {
                    handler.sendFrame(frame);
                }
            }
            return;
        }
        ClientHandler recipient = activeClients.get(target);
        if (recipient != null) {
            recipient.sendFrame(frame);
        }
    }

    public void handleFileOffer(String sender, String transferId, String recipient, String fileNameB64, long sizeBytes) {
        ClientHandler senderHandler = activeClients.get(sender);
        if (sizeBytes < 0 || sizeBytes > FileTransfer.MAX_FILE_SIZE_BYTES) {
            if (senderHandler != null) {
                senderHandler.sendFrame(Protocol.join(
                        Protocol.CMD_SYS, now(),
                        Protocol.encode("File exceeds max allowed size (" + FileTransfer.formatSize(FileTransfer.MAX_FILE_SIZE_BYTES) + ").")));
            }
            return;
        }

        ClientHandler recipientHandler = activeClients.get(recipient);
        if (recipientHandler == null) {
            if (senderHandler != null) {
                senderHandler.sendFrame(Protocol.join(
                        Protocol.CMD_SYS, now(),
                        Protocol.encode("Cannot send file: " + recipient + " is not online.")));
            }
            return;
        }

        String safeName = FileTransfer.sanitizeFileName(Protocol.decode(fileNameB64));
        activeTransfers.put(transferId, new TransferSession(transferId, sender, recipient, safeName, sizeBytes));
        recipientHandler.sendFrame(Protocol.join(
                Protocol.CMD_FILE_OFFER,
                transferId,
                sender,
                Protocol.encode(safeName),
                String.valueOf(sizeBytes)));
        log("File offer " + transferId + ": " + sender + " -> " + recipient + " (" + safeName + ", " + FileTransfer.formatSize(sizeBytes) + ")");
    }

    public void handleFileResponse(String responder, String transferId, String decision) {
        TransferSession session = activeTransfers.get(transferId);
        if (session == null || !session.recipient.equals(responder)) {
            return;
        }
        ClientHandler senderHandler = activeClients.get(session.sender);
        if (senderHandler != null) {
            senderHandler.sendFrame(Protocol.join(Protocol.CMD_FILE_RESP, transferId, responder, decision));
        }
        if (Protocol.FILE_ACCEPT.equals(decision)) {
            session.accepted = true;
        } else {
            activeTransfers.remove(transferId);
        }
    }

    public void handleFileChunk(String sender, String transferId, String chunkB64) {
        TransferSession session = activeTransfers.get(transferId);
        if (session == null || !session.sender.equals(sender) || !session.accepted) {
            return;
        }
        ClientHandler recipientHandler = activeClients.get(session.recipient);
        if (recipientHandler != null) {
            recipientHandler.sendFrame(Protocol.join(Protocol.CMD_FILE_CHUNK, transferId, sender, chunkB64));
        }
    }

    public void handleFileEnd(String sender, String transferId) {
        TransferSession session = activeTransfers.remove(transferId);
        if (session == null || !session.sender.equals(sender)) {
            return;
        }
        ClientHandler recipientHandler = activeClients.get(session.recipient);
        if (recipientHandler != null) {
            recipientHandler.sendFrame(Protocol.join(Protocol.CMD_FILE_END, transferId, sender));
        }
        log("File transfer completed: " + transferId + " (" + session.fileName + ")");
    }

    private void broadcastUserList() {
        TreeSet<String> sortedUsers = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        sortedUsers.addAll(activeClients.keySet());
        String frame = Protocol.join(Protocol.CMD_USERS, String.join(",", sortedUsers));
        broadcast(frame);
    }

    private void broadcastSystem(String message) {
        broadcast(Protocol.join(Protocol.CMD_SYS, now(), Protocol.encode(message)));
    }

    private void broadcast(String frame) {
        for (ClientHandler handler : activeClients.values()) {
            handler.sendFrame(frame);
        }
    }

    private static String now() {
        return LocalTime.now().format(TIME_FMT);
    }

    private static void log(String message) {
        System.out.println("[" + now() + "] " + message);
    }

    private static final class TransferSession {
        final String transferId;
        final String sender;
        final String recipient;
        final String fileName;
        final long sizeBytes;
        volatile boolean accepted = false;

        TransferSession(String transferId, String sender, String recipient, String fileName, long sizeBytes) {
            this.transferId = transferId;
            this.sender = sender;
            this.recipient = recipient;
            this.fileName = fileName;
            this.sizeBytes = sizeBytes;
        }
    }

    public static void main(String[] args) {
        int port = Protocol.DEFAULT_PORT;
        if (args.length >= 1) {
            try {
                port = Integer.parseInt(args[0]);
            } catch (NumberFormatException e) {
                System.err.println("Invalid port '" + args[0] + "'. Using default " + Protocol.DEFAULT_PORT + ".");
            }
        }
        new Server(port, Path.of("users.txt"), Path.of("history.log")).start();
    }
}

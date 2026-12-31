package com.echochat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Handles one connected client session on the EchoChat server.
 *
 * <p>Enforces the authentication handshake before registering the session,
 * serializes outbound socket writes for thread safety, and routes chat,
 * presence, typing, and file-transfer frames through {@link Server}.</p>
 */
public class ClientHandler implements Runnable {
    private final Socket socket;
    private final Server server;
    private final Object writeLock = new Object();

    private BufferedReader in;
    private PrintWriter out;
    private volatile String username;

    public ClientHandler(Socket socket, Server server) {
        this.socket = socket;
        this.server = server;
    }

    public String getUsername() {
        return username;
    }

    public void sendFrame(String frame) {
        synchronized (writeLock) {
            if (out != null) {
                out.println(frame);
            }
        }
    }

    public void closeSilently() {
        try {
            if (!socket.isClosed()) {
                socket.close();
            }
        } catch (IOException ignored) {
        }
    }

    @Override
    public void run() {
        try {
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);

            if (!performAuthHandshake()) {
                return;
            }

            server.replayHistory(this, username);

            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                if (!handleCommand(line)) {
                    break;
                }
            }
        } catch (IOException ignored) {
            // Client dropped connection or server shut down.
        } finally {
            server.removeActiveClient(username, this);
            closeSilently();
        }
    }

    private boolean performAuthHandshake() throws IOException {
        String authLine;
        while ((authLine = in.readLine()) != null) {
            String[] parts = Protocol.splitFrame(authLine, 4);
            if (parts.length != 4 || !Protocol.CMD_AUTH.equals(parts[0])) {
                sendFrame(Protocol.join(Protocol.RESP_AUTH_ERR, "Please authenticate first."));
                continue;
            }

            String action = parts[1];
            String requestedUser = parts[2].trim();
            String password;
            try {
                password = Protocol.decode(parts[3]);
            } catch (IllegalArgumentException e) {
                sendFrame(Protocol.join(Protocol.RESP_AUTH_ERR, "Malformed credentials encoding."));
                continue;
            }

            UserStore.AuthResult result = server.authenticate(action, requestedUser, password);
            if (!result.isOk()) {
                sendFrame(Protocol.join(Protocol.RESP_AUTH_ERR, result.getError()));
                continue;
            }

            String canonical = result.getUsername();
            if (!server.registerActiveClient(canonical, this)) {
                sendFrame(Protocol.join(Protocol.RESP_AUTH_ERR, "User '" + canonical + "' is already logged in."));
                continue;
            }

            this.username = canonical;
            sendFrame(Protocol.join(Protocol.RESP_AUTH_OK, canonical));
            server.announceClientJoined(canonical);
            return true;
        }
        return false;
    }

    private boolean handleCommand(String line) {
        String[] parts = Protocol.splitFrame(line, 5);
        String cmd = parts[0];

        switch (cmd) {
            case Protocol.CMD_MSG:
                if (parts.length >= 3) {
                    server.routeMessage(username, parts[1], parts[2]);
                }
                return true;

            case Protocol.CMD_TYPING:
                if (parts.length >= 3) {
                    server.routeTyping(username, parts[1], Boolean.parseBoolean(parts[2]));
                }
                return true;

            case Protocol.CMD_FILE_OFFER:
                if (parts.length == 5) {
                    try {
                        long sizeBytes = Long.parseLong(parts[4]);
                        server.handleFileOffer(username, parts[1], parts[2], parts[3], sizeBytes);
                    } catch (NumberFormatException ignored) {
                    }
                }
                return true;

            case Protocol.CMD_FILE_RESP:
                if (parts.length >= 4) {
                    server.handleFileResponse(username, parts[1], parts[3]);
                }
                return true;

            case Protocol.CMD_FILE_CHUNK:
                if (parts.length >= 4) {
                    server.handleFileChunk(username, parts[1], parts[3]);
                }
                return true;

            case Protocol.CMD_FILE_END:
                if (parts.length >= 3) {
                    server.handleFileEnd(username, parts[1]);
                }
                return true;

            case Protocol.CMD_LOGOUT:
                return false;

            default:
                return true;
        }
    }
}

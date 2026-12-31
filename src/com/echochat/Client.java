package com.echochat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Pure-Java command-line client for EchoChat.
 *
 * <p>Usage: {@code java -cp bin com.echochat.Client [host] [port]}</p>
 * <p>Commands once logged in:</p>
 * <ul>
 *   <li>{@code <message>} — send to {@code #All}</li>
 *   <li>{@code @username <message>} — send a direct message</li>
 *   <li>{@code /users} — show last known online users</li>
 *   <li>{@code /quit} — exit cleanly</li>
 * </ul>
 */
public class Client {
    private static volatile String onlineUsers = "";

    public static void main(String[] args) {
        String host = args.length >= 1 ? args[0] : Protocol.DEFAULT_HOST;
        int port = Protocol.DEFAULT_PORT;
        if (args.length >= 2) {
            try {
                port = Integer.parseInt(args[1]);
            } catch (NumberFormatException e) {
                System.err.println("Invalid port '" + args[1] + "'. Using default " + Protocol.DEFAULT_PORT + ".");
            }
        }

        try (Socket socket = new Socket(host, port);
             BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
             PrintWriter out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);
             BufferedReader console = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {

            String username = authenticate(console, in, out);
            if (username == null) {
                return;
            }

            System.out.println("Connected as " + username + ". Type messages for #All, '@user msg' for DM, '/users', or '/quit'.");

            Thread reader = new Thread(() -> listen(in), "echochat-cli-reader");
            reader.setDaemon(true);
            reader.start();

            String line;
            while ((line = console.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                if ("/quit".equalsIgnoreCase(trimmed)) {
                    out.println(Protocol.CMD_LOGOUT);
                    break;
                }
                if ("/users".equalsIgnoreCase(trimmed)) {
                    System.out.println("Online: " + (onlineUsers.isEmpty() ? "(none)" : onlineUsers));
                    continue;
                }
                if (trimmed.startsWith("@")) {
                    int spaceIdx = trimmed.indexOf(' ');
                    if (spaceIdx <= 1 || spaceIdx == trimmed.length() - 1) {
                        System.out.println("Usage: @username <message>");
                        continue;
                    }
                    String target = trimmed.substring(1, spaceIdx).trim();
                    String msg = trimmed.substring(spaceIdx + 1);
                    out.println(Protocol.join(Protocol.CMD_MSG, target, Protocol.encode(msg)));
                } else {
                    out.println(Protocol.join(Protocol.CMD_MSG, Protocol.GLOBAL_ROOM, Protocol.encode(trimmed)));
                }
            }
        } catch (IOException e) {
            System.err.println("Connection error: " + e.getMessage());
        }
    }

    private static String authenticate(BufferedReader console, BufferedReader in, PrintWriter out) throws IOException {
        while (true) {
            System.out.print("Action (login/register/quit): ");
            String actionInput = console.readLine();
            if (actionInput == null || "quit".equalsIgnoreCase(actionInput.trim())) {
                return null;
            }
            String action;
            if ("login".equalsIgnoreCase(actionInput.trim())) {
                action = Protocol.ACTION_LOGIN;
            } else if ("register".equalsIgnoreCase(actionInput.trim())) {
                action = Protocol.ACTION_REGISTER;
            } else {
                System.out.println("Please type 'login', 'register', or 'quit'.");
                continue;
            }

            System.out.print("Username: ");
            String user = console.readLine();
            System.out.print("Password: ");
            String pass = console.readLine();
            if (user == null || pass == null) {
                return null;
            }

            out.println(Protocol.join(Protocol.CMD_AUTH, action, user.trim(), Protocol.encode(pass)));
            String resp = in.readLine();
            if (resp == null) {
                System.out.println("Server closed the connection.");
                return null;
            }
            String[] parts = Protocol.splitFrame(resp, 2);
            if (parts.length == 2 && Protocol.RESP_AUTH_OK.equals(parts[0])) {
                return parts[1];
            }
            System.out.println("Auth failed: " + (parts.length == 2 ? parts[1] : resp));
        }
    }

    private static void listen(BufferedReader in) {
        try {
            String line;
            while ((line = in.readLine()) != null) {
                String[] parts = Protocol.splitFrame(line, 6);
                switch (parts[0]) {
                    case Protocol.CMD_USERS:
                        onlineUsers = parts.length >= 2 ? String.join(", ", Arrays.asList(parts[1].split(","))) : "";
                        break;
                    case Protocol.CMD_SYS:
                        if (parts.length >= 3) {
                            System.out.println("[" + parts[1] + "] * " + Protocol.decode(parts[2]));
                        }
                        break;
                    case Protocol.CMD_MSG:
                        if (parts.length == 6) {
                            String prefix = Protocol.GLOBAL_ROOM.equals(parts[2]) ? "[#All] " : "[DM -> " + parts[2] + "] ";
                            System.out.println("[" + parts[4] + "] " + prefix + parts[3] + ": " + Protocol.decode(parts[5]));
                        }
                        break;
                    default:
                        break;
                }
            }
        } catch (IOException ignored) {
            System.out.println("Disconnected from server.");
        }
    }
}

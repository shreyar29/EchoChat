package com.echochat;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Pure-Java Swing login and registration window for EchoChat.
 *
 * <p>Performs server-side authentication over the EchoChat wire protocol off the
 * Swing Event Dispatch Thread, supports configurable server host/port, and
 * passes the authenticated session directly to {@link ChatGUI}.</p>
 */
public class LoginGUI {
    static final Color BG_DARK = new Color(15, 23, 42);       // #0F172A
    static final Color SURFACE = new Color(30, 41, 59);       // #1E293B
    static final Color INPUT_BG = new Color(15, 23, 42);      // #0F172A
    static final Color BORDER_COLOR = new Color(51, 65, 85);  // #334155
    static final Color ACCENT = new Color(59, 130, 246);      // #3B82F6
    static final Color ACCENT_HOVER = new Color(37, 99, 235); // #2563EB
    static final Color TEXT_PRIMARY = new Color(248, 250, 252);
    static final Color TEXT_MUTED = new Color(148, 163, 184);
    static final Color SUCCESS = new Color(34, 197, 94);
    static final Color ERROR = new Color(248, 113, 113);

    private static final int CONNECT_TIMEOUT_MS = 4000;

    private final JFrame frame;
    private final JTextField hostField;
    private final JTextField portField;
    private final JTextField usernameField;
    private final JPasswordField passwordField;
    private final JButton loginButton;
    private final JButton registerButton;
    private final JLabel statusLabel;

    public LoginGUI() {
        this(Protocol.DEFAULT_HOST, Protocol.DEFAULT_PORT);
    }

    public LoginGUI(String defaultHost, int defaultPort) {
        frame = new JFrame("EchoChat - Sign In");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setMinimumSize(new Dimension(420, 470));
        frame.setResizable(false);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(BG_DARK);
        root.setBorder(new EmptyBorder(24, 28, 24, 28));

        // Header
        JPanel header = new JPanel();
        header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
        header.setBackground(BG_DARK);
        header.setBorder(new EmptyBorder(0, 0, 18, 0));

        JLabel title = new JLabel("EchoChat");
        title.setFont(new Font("SansSerif", Font.BOLD, 28));
        title.setForeground(TEXT_PRIMARY);
        title.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel subtitle = new JLabel("Pure Java Socket Messenger");
        subtitle.setFont(new Font("SansSerif", Font.PLAIN, 13));
        subtitle.setForeground(TEXT_MUTED);
        subtitle.setAlignmentX(Component.CENTER_ALIGNMENT);

        header.add(title);
        header.add(Box.createVerticalStrut(4));
        header.add(subtitle);

        // Card panel
        JPanel card = new JPanel(new GridBagLayout());
        card.setBackground(SURFACE);
        card.setBorder(BorderFactory.createCompoundBorder(
                new LineBorder(BORDER_COLOR, 1, true),
                new EmptyBorder(20, 22, 20, 22)));

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.insets = new Insets(4, 0, 4, 0);
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.weightx = 1.0;
        gbc.gridx = 0;

        // Server Host & Port row
        JPanel serverRow = new JPanel(new GridBagLayout());
        serverRow.setBackground(SURFACE);
        GridBagConstraints sgbc = new GridBagConstraints();
        sgbc.fill = GridBagConstraints.HORIZONTAL;
        sgbc.gridy = 0;

        sgbc.gridx = 0;
        sgbc.weightx = 0.72;
        sgbc.insets = new Insets(0, 0, 2, 8);
        serverRow.add(createLabel("Server Host"), sgbc);

        sgbc.gridx = 1;
        sgbc.weightx = 0.28;
        sgbc.insets = new Insets(0, 0, 2, 0);
        serverRow.add(createLabel("Port"), sgbc);

        hostField = createTextField(defaultHost);
        portField = createTextField(String.valueOf(defaultPort));

        sgbc.gridy = 1;
        sgbc.gridx = 0;
        sgbc.weightx = 0.72;
        sgbc.insets = new Insets(0, 0, 0, 8);
        serverRow.add(hostField, sgbc);

        sgbc.gridx = 1;
        sgbc.weightx = 0.28;
        sgbc.insets = new Insets(0, 0, 0, 0);
        serverRow.add(portField, sgbc);

        gbc.gridy = 0;
        card.add(serverRow, gbc);

        gbc.gridy = 1;
        gbc.insets = new Insets(12, 0, 2, 0);
        card.add(createLabel("Username"), gbc);

        usernameField = createTextField("");
        gbc.gridy = 2;
        gbc.insets = new Insets(0, 0, 8, 0);
        card.add(usernameField, gbc);

        gbc.gridy = 3;
        gbc.insets = new Insets(4, 0, 2, 0);
        card.add(createLabel("Password"), gbc);

        passwordField = createPasswordField();
        gbc.gridy = 4;
        gbc.insets = new Insets(0, 0, 14, 0);
        card.add(passwordField, gbc);

        // Buttons row
        JPanel buttons = new JPanel(new GridLayout(1, 2, 10, 0));
        buttons.setBackground(SURFACE);
        loginButton = createButton("Sign In", ACCENT, ACCENT_HOVER, TEXT_PRIMARY);
        registerButton = createButton("Register", new Color(51, 65, 85), new Color(71, 85, 105), TEXT_PRIMARY);
        buttons.add(loginButton);
        buttons.add(registerButton);

        gbc.gridy = 5;
        gbc.insets = new Insets(0, 0, 10, 0);
        card.add(buttons, gbc);

        statusLabel = new JLabel(" ");
        statusLabel.setFont(new Font("SansSerif", Font.PLAIN, 12));
        statusLabel.setForeground(TEXT_MUTED);
        statusLabel.setHorizontalAlignment(SwingConstants.CENTER);
        gbc.gridy = 6;
        gbc.insets = new Insets(2, 0, 0, 0);
        card.add(statusLabel, gbc);

        // Wire actions
        loginButton.addActionListener(e -> submitAuth(Protocol.ACTION_LOGIN));
        registerButton.addActionListener(e -> submitAuth(Protocol.ACTION_REGISTER));
        usernameField.addActionListener(e -> passwordField.requestFocusInWindow());
        passwordField.addActionListener(e -> submitAuth(Protocol.ACTION_LOGIN));

        root.add(header, BorderLayout.NORTH);
        root.add(card, BorderLayout.CENTER);

        frame.setContentPane(root);
        frame.pack();
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
        usernameField.requestFocusInWindow();
    }

    private void submitAuth(String action) {
        String host = hostField.getText().trim();
        String portText = portField.getText().trim();
        String username = usernameField.getText().trim();
        String password = new String(passwordField.getPassword());

        if (host.isEmpty()) {
            setStatus("Server host cannot be empty.", ERROR);
            return;
        }
        int port;
        try {
            port = Integer.parseInt(portText);
            if (port < 1 || port > 65535) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException e) {
            setStatus("Port must be a number between 1 and 65535.", ERROR);
            return;
        }
        if (username.isEmpty() || password.isEmpty()) {
            setStatus("Please enter both username and password.", ERROR);
            return;
        }

        setBusy(true, Protocol.ACTION_REGISTER.equals(action) ? "Creating account..." : "Connecting...");

        new Thread(() -> {
            Socket socket = null;
            try {
                socket = new Socket();
                socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
                BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                PrintWriter out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);

                out.println(Protocol.join(Protocol.CMD_AUTH, action, username, Protocol.encode(password)));
                String response = in.readLine();
                if (response == null) {
                    closeQuietly(socket);
                    SwingUtilities.invokeLater(() -> setBusy(false, "Server closed the connection.", ERROR));
                    return;
                }

                String[] parts = Protocol.splitFrame(response, 2);
                if (parts.length == 2 && Protocol.RESP_AUTH_OK.equals(parts[0])) {
                    String canonicalUser = parts[1];
                    Socket authenticatedSocket = socket;
                    SwingUtilities.invokeLater(() -> {
                        frame.dispose();
                        new ChatGUI(canonicalUser, authenticatedSocket, in, out, host, port);
                    });
                } else {
                    String errorMsg = (parts.length == 2) ? parts[1] : "Authentication failed.";
                    closeQuietly(socket);
                    SwingUtilities.invokeLater(() -> setBusy(false, errorMsg, ERROR));
                }
            } catch (IOException ex) {
                closeQuietly(socket);
                SwingUtilities.invokeLater(() ->
                        setBusy(false, "Cannot reach server at " + host + ":" + port, ERROR));
            }
        }, "echochat-auth").start();
    }

    private void setBusy(boolean busy, String message) {
        setBusy(busy, message, TEXT_MUTED);
    }

    private void setBusy(boolean busy, String message, Color color) {
        loginButton.setEnabled(!busy);
        registerButton.setEnabled(!busy);
        hostField.setEnabled(!busy);
        portField.setEnabled(!busy);
        usernameField.setEnabled(!busy);
        passwordField.setEnabled(!busy);
        setStatus(message, color);
    }

    private void setStatus(String message, Color color) {
        statusLabel.setText(message);
        statusLabel.setForeground(color);
    }

    private static void closeQuietly(Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static JLabel createLabel(String text) {
        JLabel label = new JLabel(text);
        label.setFont(new Font("SansSerif", Font.BOLD, 12));
        label.setForeground(TEXT_MUTED);
        return label;
    }

    static JTextField createTextField(String initial) {
        JTextField field = new JTextField(initial);
        styleInput(field);
        return field;
    }

    static JPasswordField createPasswordField() {
        JPasswordField field = new JPasswordField();
        styleInput(field);
        return field;
    }

    private static void styleInput(JTextField field) {
        field.setBackground(INPUT_BG);
        field.setForeground(TEXT_PRIMARY);
        field.setCaretColor(TEXT_PRIMARY);
        field.setFont(new Font("SansSerif", Font.PLAIN, 14));
        field.setBorder(BorderFactory.createCompoundBorder(
                new LineBorder(BORDER_COLOR, 1, true),
                new EmptyBorder(8, 10, 8, 10)));
    }

    static JButton createButton(String text, Color base, Color hover, Color fg) {
        JButton button = new JButton(text);
        button.setBackground(base);
        button.setForeground(fg);
        button.setFocusPainted(false);
        button.setFont(new Font("SansSerif", Font.BOLD, 13));
        button.setBorder(new EmptyBorder(9, 14, 9, 14));
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.setOpaque(true);
        button.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                if (button.isEnabled()) {
                    button.setBackground(hover);
                }
            }

            @Override
            public void mouseExited(MouseEvent e) {
                button.setBackground(base);
            }
        });
        return button;
    }

    public static void main(String[] args) {
        String host = args.length >= 1 ? args[0] : Protocol.DEFAULT_HOST;
        int port = Protocol.DEFAULT_PORT;
        if (args.length >= 2) {
            try {
                port = Integer.parseInt(args[1]);
            } catch (NumberFormatException ignored) {
            }
        }
        int finalPort = port;
        SwingUtilities.invokeLater(() -> new LoginGUI(host, finalPort));
    }
}

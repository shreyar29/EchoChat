package com.echochat;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.net.Socket;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pure-Java Swing chat interface for EchoChat.
 *
 * <p>Features:</p>
 * <ul>
 *   <li>Dark Slate/Indigo UI built solely with standard Java Swing</li>
 *   <li>Sidebar with {@code #All} group room, live online users, and unread badges</li>
 *   <li>Per-conversation message history with styled timestamps and sender colors</li>
 *   <li>Real-time typing indicator with automatic inactivity timeout</li>
 *   <li>Server-relayed chunked file transfer with Accept/Decline &amp; Save As dialogs</li>
 *   <li>Strict Swing EDT safety for all incoming network events</li>
 * </ul>
 */
public class ChatGUI {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");
    private static final Color SELF_COLOR = new Color(96, 165, 250);
    private static final Color OTHER_COLOR = new Color(52, 211, 153);
    private static final Color SYS_COLOR = new Color(148, 163, 184);
    private static final Color SELECTED_BG = new Color(51, 65, 85);

    private final String username;
    private final Socket socket;
    private final BufferedReader in;
    private final PrintWriter out;
    private final Object writeLock = new Object();
    private final String host;
    private final int port;

    private final JFrame frame;
    private final DefaultListModel<String> userListModel = new DefaultListModel<>();
    private final JList<String> userList;
    private final JLabel activeChatTitle;
    private final JLabel activeChatSub;
    private final JLabel typingLabel;
    private final JLabel statusDot;
    private final JTextPane chatPane;
    private final StyledDocument chatDoc;
    private final JTextField messageField;
    private final JButton sendButton;
    private final JButton attachButton;

    private final Map<String, List<RenderedEntry>> conversations = new HashMap<>();
    private final Map<String, Integer> unreadCounts = new HashMap<>();
    private final Map<String, OutgoingTransfer> outgoingTransfers = new ConcurrentHashMap<>();
    private final Map<String, IncomingTransfer> incomingTransfers = new ConcurrentHashMap<>();

    private String activeConversation = Protocol.GLOBAL_ROOM;
    private boolean locallyTyping = false;
    private boolean loggingOut = false;
    private final Timer localTypingTimer;
    private final Timer remoteTypingTimer;

    public ChatGUI(String username, Socket socket, BufferedReader in, PrintWriter out, String host, int port) {
        this.username = username;
        this.socket = socket;
        this.in = in;
        this.out = out;
        this.host = host;
        this.port = port;

        conversations.put(Protocol.GLOBAL_ROOM, new ArrayList<>());
        userListModel.addElement(Protocol.GLOBAL_ROOM);

        frame = new JFrame("EchoChat - " + username);
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setSize(860, 580);
        frame.setMinimumSize(new Dimension(680, 440));

        // Sidebar
        JPanel sidebar = new JPanel(new BorderLayout());
        sidebar.setBackground(LoginGUI.SURFACE);
        sidebar.setPreferredSize(new Dimension(220, 0));
        sidebar.setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, LoginGUI.BORDER_COLOR));

        JPanel profileBar = new JPanel(new BorderLayout(8, 0));
        profileBar.setBackground(new Color(23, 32, 48));
        profileBar.setBorder(new EmptyBorder(14, 14, 14, 14));

        JLabel userBadge = new JLabel(username);
        userBadge.setFont(new Font("SansSerif", Font.BOLD, 14));
        userBadge.setForeground(LoginGUI.TEXT_PRIMARY);

        statusDot = new JLabel("Online");
        statusDot.setFont(new Font("SansSerif", Font.PLAIN, 11));
        statusDot.setForeground(LoginGUI.SUCCESS);

        JPanel profileText = new JPanel();
        profileText.setLayout(new BoxLayout(profileText, BoxLayout.Y_AXIS));
        profileText.setBackground(new Color(23, 32, 48));
        profileText.add(userBadge);
        profileText.add(statusDot);

        JButton logoutButton = LoginGUI.createButton("Exit", new Color(71, 85, 105), new Color(100, 116, 139), LoginGUI.TEXT_PRIMARY);
        logoutButton.setFont(new Font("SansSerif", Font.BOLD, 11));
        logoutButton.setBorder(new EmptyBorder(5, 10, 5, 10));
        logoutButton.addActionListener(e -> logout());

        profileBar.add(profileText, BorderLayout.CENTER);
        profileBar.add(logoutButton, BorderLayout.EAST);

        JLabel channelsHeader = new JLabel("CONVERSATIONS");
        channelsHeader.setFont(new Font("SansSerif", Font.BOLD, 11));
        channelsHeader.setForeground(LoginGUI.TEXT_MUTED);
        channelsHeader.setBorder(new EmptyBorder(12, 14, 6, 14));

        userList = new JList<>(userListModel);
        userList.setBackground(LoginGUI.SURFACE);
        userList.setForeground(LoginGUI.TEXT_PRIMARY);
        userList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        userList.setSelectedIndex(0);
        userList.setFixedCellHeight(38);
        userList.setCellRenderer(new ConversationCellRenderer());
        userList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                String selected = userList.getSelectedValue();
                if (selected != null && !selected.equals(activeConversation)) {
                    switchConversation(selected);
                }
            }
        });

        JScrollPane userScroll = new JScrollPane(userList);
        userScroll.setBorder(BorderFactory.createEmptyBorder());
        userScroll.getViewport().setBackground(LoginGUI.SURFACE);

        JPanel sidebarCenter = new JPanel(new BorderLayout());
        sidebarCenter.setBackground(LoginGUI.SURFACE);
        sidebarCenter.add(channelsHeader, BorderLayout.NORTH);
        sidebarCenter.add(userScroll, BorderLayout.CENTER);

        sidebar.add(profileBar, BorderLayout.NORTH);
        sidebar.add(sidebarCenter, BorderLayout.CENTER);

        // Main chat area
        JPanel mainPanel = new JPanel(new BorderLayout());
        mainPanel.setBackground(LoginGUI.BG_DARK);

        JPanel chatHeader = new JPanel(new BorderLayout());
        chatHeader.setBackground(LoginGUI.SURFACE);
        chatHeader.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, LoginGUI.BORDER_COLOR),
                new EmptyBorder(12, 18, 12, 18)));

        activeChatTitle = new JLabel(Protocol.GLOBAL_ROOM + "  (Group Chat)");
        activeChatTitle.setFont(new Font("SansSerif", Font.BOLD, 16));
        activeChatTitle.setForeground(LoginGUI.TEXT_PRIMARY);

        activeChatSub = new JLabel("Broadcasts to all online users");
        activeChatSub.setFont(new Font("SansSerif", Font.PLAIN, 12));
        activeChatSub.setForeground(LoginGUI.TEXT_MUTED);

        JPanel headerText = new JPanel(new GridLayout(2, 1, 0, 2));
        headerText.setBackground(LoginGUI.SURFACE);
        headerText.add(activeChatTitle);
        headerText.add(activeChatSub);
        chatHeader.add(headerText, BorderLayout.CENTER);

        chatPane = new JTextPane();
        chatPane.setEditable(false);
        chatPane.setBackground(LoginGUI.BG_DARK);
        chatPane.setForeground(LoginGUI.TEXT_PRIMARY);
        chatPane.setFont(new Font("SansSerif", Font.PLAIN, 14));
        chatPane.setBorder(new EmptyBorder(12, 16, 12, 16));
        chatDoc = chatPane.getStyledDocument();

        JScrollPane chatScroll = new JScrollPane(chatPane);
        chatScroll.setBorder(BorderFactory.createEmptyBorder());
        chatScroll.getViewport().setBackground(LoginGUI.BG_DARK);

        // Bottom composer
        JPanel bottomPanel = new JPanel(new BorderLayout());
        bottomPanel.setBackground(LoginGUI.SURFACE);
        bottomPanel.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, LoginGUI.BORDER_COLOR));

        typingLabel = new JLabel(" ");
        typingLabel.setFont(new Font("SansSerif", Font.ITALIC, 11));
        typingLabel.setForeground(LoginGUI.TEXT_MUTED);
        typingLabel.setBorder(new EmptyBorder(4, 16, 0, 16));

        JPanel composer = new JPanel(new BorderLayout(8, 0));
        composer.setBackground(LoginGUI.SURFACE);
        composer.setBorder(new EmptyBorder(6, 14, 12, 14));

        attachButton = LoginGUI.createButton("Attach", new Color(51, 65, 85), new Color(71, 85, 105), LoginGUI.TEXT_PRIMARY);
        attachButton.setToolTipText("Send a file to the selected user");
        attachButton.addActionListener(e -> chooseAndSendFile());

        messageField = LoginGUI.createTextField("");
        messageField.addActionListener(e -> sendMessage());

        sendButton = LoginGUI.createButton("Send", LoginGUI.ACCENT, LoginGUI.ACCENT_HOVER, LoginGUI.TEXT_PRIMARY);
        sendButton.addActionListener(e -> sendMessage());

        composer.add(attachButton, BorderLayout.WEST);
        composer.add(messageField, BorderLayout.CENTER);
        composer.add(sendButton, BorderLayout.EAST);

        bottomPanel.add(typingLabel, BorderLayout.NORTH);
        bottomPanel.add(composer, BorderLayout.CENTER);

        mainPanel.add(chatHeader, BorderLayout.NORTH);
        mainPanel.add(chatScroll, BorderLayout.CENTER);
        mainPanel.add(bottomPanel, BorderLayout.SOUTH);

        frame.setLayout(new BorderLayout());
        frame.add(sidebar, BorderLayout.WEST);
        frame.add(mainPanel, BorderLayout.CENTER);
        frame.setLocationRelativeTo(null);

        // Typing timers
        localTypingTimer = new Timer(1600, e -> setLocallyTyping(false));
        localTypingTimer.setRepeats(false);

        remoteTypingTimer = new Timer(2600, e -> typingLabel.setText(" "));
        remoteTypingTimer.setRepeats(false);

        messageField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                notifyTyping();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                notifyTyping();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
            }
        });

        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                closeConnection();
            }
        });

        updateAttachButtonState();
        frame.setVisible(true);
        messageField.requestFocusInWindow();

        startReaderThread();
    }

    private void startReaderThread() {
        new Thread(() -> {
            try {
                String line;
                while ((line = in.readLine()) != null) {
                    handleServerFrame(line);
                }
            } catch (IOException ignored) {
                // Socket closed cleanly or dropped.
            } finally {
                if (!loggingOut) {
                    SwingUtilities.invokeLater(() -> {
                        statusDot.setText("Offline");
                        statusDot.setForeground(LoginGUI.ERROR);
                        sendButton.setEnabled(false);
                        attachButton.setEnabled(false);
                        appendEntry(activeConversation, RenderedEntry.system(now(), "Disconnected from server."));
                    });
                }
            }
        }, "echochat-reader").start();
    }

    private void handleServerFrame(String line) {
        String[] parts = Protocol.splitFrame(line, 6);
        String cmd = parts[0];

        switch (cmd) {
            case Protocol.CMD_USERS:
                String listPayload = parts.length >= 2 ? parts[1] : "";
                SwingUtilities.invokeLater(() -> updateUserList(listPayload));
                break;

            case Protocol.CMD_SYS:
                if (parts.length >= 3) {
                    String ts = parts[1];
                    String text = Protocol.decode(parts[2]);
                    SwingUtilities.invokeLater(() -> appendEntry(activeConversation, RenderedEntry.system(ts, text)));
                }
                break;

            case Protocol.CMD_MSG:
                if (parts.length == 6) {
                    String target = parts[2];
                    String sender = parts[3];
                    String ts = parts[4];
                    String text = Protocol.decode(parts[5]);
                    String convKey = Protocol.conversationKey(target, sender, username);
                    SwingUtilities.invokeLater(() -> {
                        appendEntry(convKey, RenderedEntry.message(ts, sender, text, sender.equals(username)));
                        if (activeConversation.equals(convKey)) {
                            typingLabel.setText(" ");
                        }
                    });
                }
                break;

            case Protocol.CMD_TYPING:
                if (parts.length >= 4) {
                    String target = parts[1];
                    String sender = parts[2];
                    boolean isTyping = Boolean.parseBoolean(parts[3]);
                    String convKey = Protocol.conversationKey(target, sender, username);
                    SwingUtilities.invokeLater(() -> {
                        if (activeConversation.equals(convKey)) {
                            if (isTyping) {
                                typingLabel.setText(sender + " is typing...");
                                remoteTypingTimer.restart();
                            } else {
                                typingLabel.setText(" ");
                            }
                        }
                    });
                }
                break;

            case Protocol.CMD_FILE_OFFER:
                if (parts.length == 5) {
                    String transferId = parts[1];
                    String sender = parts[2];
                    String fileName = FileTransfer.sanitizeFileName(Protocol.decode(parts[3]));
                    long size = Long.parseLong(parts[4]);
                    SwingUtilities.invokeLater(() -> promptIncomingFile(transferId, sender, fileName, size));
                }
                break;

            case Protocol.CMD_FILE_RESP:
                if (parts.length >= 4) {
                    String transferId = parts[1];
                    String responder = parts[2];
                    String decision = parts[3];
                    handleFileResponse(transferId, responder, decision);
                }
                break;

            case Protocol.CMD_FILE_CHUNK:
                if (parts.length >= 4) {
                    handleIncomingChunk(parts[1], parts[3]);
                }
                break;

            case Protocol.CMD_FILE_END:
                if (parts.length >= 3) {
                    finishIncomingTransfer(parts[1], parts[2]);
                }
                break;

            default:
                break;
        }
    }

    private void updateUserList(String csv) {
        String current = activeConversation;
        userListModel.clear();
        userListModel.addElement(Protocol.GLOBAL_ROOM);

        boolean currentStillPresent = Protocol.GLOBAL_ROOM.equals(current);
        for (String user : csv.split(",")) {
            String trimmed = user.trim();
            if (!trimmed.isEmpty() && !trimmed.equals(username)) {
                userListModel.addElement(trimmed);
                conversations.computeIfAbsent(trimmed, k -> new ArrayList<>());
                if (trimmed.equals(current)) {
                    currentStillPresent = true;
                }
            }
        }

        if (currentStillPresent) {
            userList.setSelectedValue(current, false);
        } else {
            userList.setSelectedIndex(0);
            switchConversation(Protocol.GLOBAL_ROOM);
        }
        userList.repaint();
        updateAttachButtonState();
    }

    private void switchConversation(String conversationKey) {
        activeConversation = conversationKey;
        unreadCounts.remove(conversationKey);
        typingLabel.setText(" ");

        if (Protocol.GLOBAL_ROOM.equals(conversationKey)) {
            activeChatTitle.setText(Protocol.GLOBAL_ROOM + "  (Group Chat)");
            activeChatSub.setText("Broadcasts to all online users");
        } else {
            activeChatTitle.setText(conversationKey);
            activeChatSub.setText("Direct message");
        }
        activeChatTitle.revalidate();
        activeChatSub.revalidate();

        updateAttachButtonState();
        renderActiveConversation();
        userList.repaint();
        messageField.requestFocusInWindow();
    }

    private void updateAttachButtonState() {
        boolean connected = !socket.isClosed();
        attachButton.setEnabled(connected);
        if (!connected) {
            attachButton.setToolTipText("Disconnected from server");
        } else if (Protocol.GLOBAL_ROOM.equals(activeConversation)) {
            attachButton.setToolTipText("Send a file to an online user or everyone");
        } else {
            attachButton.setToolTipText("Send a file to " + activeConversation);
        }
    }

    private void sendMessage() {
        String text = messageField.getText().trim();
        if (text.isEmpty() || socket.isClosed()) {
            return;
        }
        setLocallyTyping(false);
        sendFrame(Protocol.join(Protocol.CMD_MSG, activeConversation, Protocol.encode(text)));
        messageField.setText("");
    }

    private void notifyTyping() {
        if (socket.isClosed()) {
            return;
        }
        boolean hasText = !messageField.getText().trim().isEmpty();
        if (hasText) {
            if (!locallyTyping) {
                setLocallyTyping(true);
            }
            localTypingTimer.restart();
        } else if (locallyTyping) {
            setLocallyTyping(false);
        }
    }

    private void setLocallyTyping(boolean typing) {
        if (locallyTyping == typing) {
            return;
        }
        locallyTyping = typing;
        if (!socket.isClosed()) {
            sendFrame(Protocol.join(Protocol.CMD_TYPING, activeConversation, String.valueOf(typing)));
        }
    }

    private void chooseAndSendFile() {
        if (socket.isClosed()) {
            return;
        }

        List<String> recipients = new ArrayList<>();
        String dialogTargetLabel;

        if (Protocol.GLOBAL_ROOM.equals(activeConversation)) {
            List<String> onlineOthers = new ArrayList<>();
            for (int i = 0; i < userListModel.size(); i++) {
                String entry = userListModel.get(i);
                if (!Protocol.GLOBAL_ROOM.equals(entry) && !entry.equals(username)) {
                    onlineOthers.add(entry);
                }
            }
            if (onlineOthers.isEmpty()) {
                JOptionPane.showMessageDialog(
                        frame,
                        "No other users are online right now.\n"
                                + "Launch a second client window (java -cp bin com.echochat.LoginGUI) to send a file.",
                        "No Recipient Online",
                        JOptionPane.INFORMATION_MESSAGE);
                return;
            }

            if (onlineOthers.size() == 1) {
                recipients.add(onlineOthers.get(0));
                dialogTargetLabel = onlineOthers.get(0);
            } else {
                String allOption = "Everyone online (" + onlineOthers.size() + ")";
                String[] options = new String[onlineOthers.size() + 1];
                options[0] = allOption;
                for (int i = 0; i < onlineOthers.size(); i++) {
                    options[i + 1] = onlineOthers.get(i);
                }
                Object chosen = JOptionPane.showInputDialog(
                        frame,
                        "Choose who should receive the file:",
                        "Send File",
                        JOptionPane.PLAIN_MESSAGE,
                        null,
                        options,
                        allOption);
                if (chosen == null) {
                    return;
                }
                if (allOption.equals(chosen)) {
                    recipients.addAll(onlineOthers);
                    dialogTargetLabel = allOption;
                } else {
                    recipients.add(chosen.toString());
                    dialogTargetLabel = chosen.toString();
                }
            }
        } else {
            recipients.add(activeConversation);
            dialogTargetLabel = activeConversation;
        }

        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Select file to send to " + dialogTargetLabel);
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File file = chooser.getSelectedFile();
        if (!file.isFile()) {
            return;
        }
        if (file.length() > FileTransfer.MAX_FILE_SIZE_BYTES) {
            JOptionPane.showMessageDialog(frame,
                    "File exceeds max limit of " + FileTransfer.formatSize(FileTransfer.MAX_FILE_SIZE_BYTES) + ".",
                    "File Too Large", JOptionPane.WARNING_MESSAGE);
            return;
        }

        String safeName = FileTransfer.sanitizeFileName(file.getName());
        for (String recipient : recipients) {
            String transferId = UUID.randomUUID().toString().substring(0, 8);
            outgoingTransfers.put(transferId, new OutgoingTransfer(file, recipient, safeName));
            sendFrame(Protocol.join(
                    Protocol.CMD_FILE_OFFER,
                    transferId,
                    recipient,
                    Protocol.encode(safeName),
                    String.valueOf(file.length())));

            appendEntry(recipient, RenderedEntry.system(now(),
                    "Offered file '" + safeName + "' (" + FileTransfer.formatSize(file.length()) + "). Waiting for acceptance..."));
        }
        if (Protocol.GLOBAL_ROOM.equals(activeConversation)) {
            appendEntry(Protocol.GLOBAL_ROOM, RenderedEntry.system(now(),
                    "Offered file '" + safeName + "' (" + FileTransfer.formatSize(file.length()) + ") to " + dialogTargetLabel + "."));
        }
    }

    private void handleFileResponse(String transferId, String responder, String decision) {
        OutgoingTransfer transfer = outgoingTransfers.remove(transferId);
        if (transfer == null) {
            return;
        }
        if (!Protocol.FILE_ACCEPT.equals(decision)) {
            SwingUtilities.invokeLater(() -> appendEntry(responder,
                    RenderedEntry.system(now(), responder + " declined file '" + transfer.fileName + "'.")));
            return;
        }

        // Stream chunks off the EDT so the UI stays responsive.
        new Thread(() -> {
            byte[] buffer = new byte[FileTransfer.CHUNK_SIZE_BYTES];
            try (FileInputStream fis = new FileInputStream(transfer.file)) {
                int read;
                while ((read = fis.read(buffer)) != -1) {
                    sendFrame(Protocol.join(
                            Protocol.CMD_FILE_CHUNK,
                            transferId,
                            transfer.recipient,
                            Protocol.encodeBytes(buffer, read)));
                }
                sendFrame(Protocol.join(Protocol.CMD_FILE_END, transferId, transfer.recipient));
                SwingUtilities.invokeLater(() -> appendEntry(transfer.recipient,
                        RenderedEntry.system(now(), "Sent file '" + transfer.fileName + "' (" + FileTransfer.formatSize(transfer.file.length()) + ").")));
            } catch (IOException e) {
                SwingUtilities.invokeLater(() -> appendEntry(transfer.recipient,
                        RenderedEntry.system(now(), "Failed to send file '" + transfer.fileName + "': " + e.getMessage())));
            }
        }, "echochat-file-send-" + transferId).start();
    }

    private void promptIncomingFile(String transferId, String sender, String fileName, long size) {
        int choice = JOptionPane.showConfirmDialog(
                frame,
                sender + " wants to send you:\n" + fileName + " (" + FileTransfer.formatSize(size) + ")\nAccept?",
                "Incoming File Transfer",
                JOptionPane.YES_NO_OPTION);

        if (choice != JOptionPane.YES_OPTION) {
            sendFrame(Protocol.join(Protocol.CMD_FILE_RESP, transferId, sender, Protocol.FILE_REJECT));
            appendEntry(sender, RenderedEntry.system(now(), "Declined file '" + fileName + "' from " + sender + "."));
            return;
        }

        JFileChooser saver = new JFileChooser();
        saver.setDialogTitle("Save incoming file");
        saver.setSelectedFile(new File(fileName));
        if (saver.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) {
            sendFrame(Protocol.join(Protocol.CMD_FILE_RESP, transferId, sender, Protocol.FILE_REJECT));
            return;
        }

        File targetFile = saver.getSelectedFile();
        try {
            OutputStream fileOut = new BufferedOutputStream(new FileOutputStream(targetFile));
            incomingTransfers.put(transferId, new IncomingTransfer(targetFile, fileOut, sender, fileName));
            sendFrame(Protocol.join(Protocol.CMD_FILE_RESP, transferId, sender, Protocol.FILE_ACCEPT));
            appendEntry(sender, RenderedEntry.system(now(), "Receiving file '" + fileName + "'..."));
        } catch (IOException e) {
            sendFrame(Protocol.join(Protocol.CMD_FILE_RESP, transferId, sender, Protocol.FILE_REJECT));
            JOptionPane.showMessageDialog(frame, "Cannot write to file: " + e.getMessage(), "File Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void handleIncomingChunk(String transferId, String chunkB64) {
        IncomingTransfer transfer = incomingTransfers.get(transferId);
        if (transfer == null) {
            return;
        }
        try {
            byte[] data = Protocol.decodeBytes(chunkB64);
            transfer.out.write(data);
            transfer.bytesReceived += data.length;
        } catch (IOException | IllegalArgumentException e) {
            closeIncomingTransfer(transferId);
            SwingUtilities.invokeLater(() -> appendEntry(transfer.sender,
                    RenderedEntry.system(now(), "Error receiving file '" + transfer.fileName + "'.")));
        }
    }

    private void finishIncomingTransfer(String transferId, String sender) {
        IncomingTransfer transfer = closeIncomingTransfer(transferId);
        if (transfer != null) {
            SwingUtilities.invokeLater(() -> appendEntry(sender,
                    RenderedEntry.system(now(), "Saved '" + transfer.fileName + "' ("
                            + FileTransfer.formatSize(transfer.bytesReceived) + ") to " + transfer.targetFile.getAbsolutePath())));
        }
    }

    private IncomingTransfer closeIncomingTransfer(String transferId) {
        IncomingTransfer transfer = incomingTransfers.remove(transferId);
        if (transfer != null) {
            try {
                transfer.out.flush();
                transfer.out.close();
            } catch (IOException ignored) {
            }
        }
        return transfer;
    }

    private void appendEntry(String convKey, RenderedEntry entry) {
        conversations.computeIfAbsent(convKey, k -> new ArrayList<>()).add(entry);
        if (activeConversation.equals(convKey)) {
            appendToDocument(entry);
        } else if (!entry.isSystem) {
            unreadCounts.merge(convKey, 1, Integer::sum);
            userList.repaint();
        }
    }

    private void renderActiveConversation() {
        try {
            chatDoc.remove(0, chatDoc.getLength());
        } catch (BadLocationException ignored) {
        }
        List<RenderedEntry> entries = conversations.getOrDefault(activeConversation, List.of());
        for (RenderedEntry entry : entries) {
            appendToDocument(entry);
        }
    }

    private void appendToDocument(RenderedEntry entry) {
        try {
            if (entry.isSystem) {
                chatDoc.insertString(chatDoc.getLength(), "[" + entry.timestamp + "]  " + entry.text + "\n", style(SYS_COLOR, false, true));
            } else {
                chatDoc.insertString(chatDoc.getLength(), "[" + entry.timestamp + "] ", style(SYS_COLOR, false, false));
                chatDoc.insertString(chatDoc.getLength(), entry.sender + ": ", style(entry.isSelf ? SELF_COLOR : OTHER_COLOR, true, false));
                chatDoc.insertString(chatDoc.getLength(), entry.text + "\n", style(LoginGUI.TEXT_PRIMARY, false, false));
            }
            chatPane.setCaretPosition(chatDoc.getLength());
        } catch (BadLocationException ignored) {
        }
    }

    private static SimpleAttributeSet style(Color color, boolean bold, boolean italic) {
        SimpleAttributeSet attrs = new SimpleAttributeSet();
        StyleConstants.setForeground(attrs, color);
        StyleConstants.setBold(attrs, bold);
        StyleConstants.setItalic(attrs, italic);
        return attrs;
    }

    private void sendFrame(String frame) {
        synchronized (writeLock) {
            out.println(frame);
        }
    }

    private void logout() {
        loggingOut = true;
        closeConnection();
        frame.dispose();
        SwingUtilities.invokeLater(() -> new LoginGUI(host, port));
    }

    private void closeConnection() {
        localTypingTimer.stop();
        remoteTypingTimer.stop();
        for (String id : new ArrayList<>(incomingTransfers.keySet())) {
            closeIncomingTransfer(id);
        }
        try {
            if (!socket.isClosed()) {
                sendFrame(Protocol.CMD_LOGOUT);
                socket.close();
            }
        } catch (IOException ignored) {
        }
    }

    private static String now() {
        return LocalTime.now().format(TIME_FMT);
    }

    private final class ConversationCellRenderer extends DefaultListCellRenderer {
        private static final long serialVersionUID = 1L;

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            String conv = String.valueOf(value);
            int unread = unreadCounts.getOrDefault(conv, 0);
            String display = unread > 0 ? conv + "  (" + unread + ")" : conv;
            label.setText(display);
            label.setBorder(new EmptyBorder(0, 14, 0, 14));
            label.setFont(new Font("SansSerif", unread > 0 || isSelected ? Font.BOLD : Font.PLAIN, 13));
            label.setBackground(isSelected ? SELECTED_BG : LoginGUI.SURFACE);
            label.setForeground(unread > 0 ? SELF_COLOR : (isSelected ? LoginGUI.TEXT_PRIMARY : new Color(203, 213, 225)));
            return label;
        }
    }

    private static final class RenderedEntry {
        final String timestamp;
        final String sender;
        final String text;
        final boolean isSelf;
        final boolean isSystem;

        private RenderedEntry(String timestamp, String sender, String text, boolean isSelf, boolean isSystem) {
            this.timestamp = timestamp;
            this.sender = sender;
            this.text = text;
            this.isSelf = isSelf;
            this.isSystem = isSystem;
        }

        static RenderedEntry message(String ts, String sender, String text, boolean isSelf) {
            return new RenderedEntry(ts, sender, text, isSelf, false);
        }

        static RenderedEntry system(String ts, String text) {
            return new RenderedEntry(ts, null, text, false, true);
        }
    }

    private static final class OutgoingTransfer {
        final File file;
        final String recipient;
        final String fileName;

        OutgoingTransfer(File file, String recipient, String fileName) {
            this.file = file;
            this.recipient = recipient;
            this.fileName = fileName;
        }
    }

    private static final class IncomingTransfer {
        final File targetFile;
        final OutputStream out;
        final String sender;
        final String fileName;
        long bytesReceived = 0;

        IncomingTransfer(File targetFile, OutputStream out, String sender, String fileName) {
            this.targetFile = targetFile;
            this.out = out;
            this.sender = sender;
            this.fileName = fileName;
        }
    }

    public static void main(String[] args) {
        LoginGUI.main(args);
    }
}

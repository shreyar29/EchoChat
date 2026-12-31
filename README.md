# EchoChat — Pure Java Client–Server Chat Application

![Java](https://img.shields.io/badge/Java-17%2B-ED8B00?logo=openjdk&logoColor=white)
![Dependencies](https://img.shields.io/badge/Dependencies-None%20(Pure%20JDK)-22C55E)
![UI](https://img.shields.io/badge/UI-Java%20Swing-3B82F6)
![License](https://img.shields.io/badge/License-MIT-slate)

EchoChat is a **100% pure Java** (JDK 17+, zero external dependencies) multi-client chat and file-transfer application built with **TCP Sockets**, **Java Swing**, **Concurrency APIs**, **PBKDF2 Cryptography**, and **NIO File Persistence**.

---

## Features

- **Server-Side Authentication & Security**
  - Centralized `LOGIN` / `REGISTER` handled on the server
  - Salted `PBKDF2WithHmacSHA256` password hashing (`120,000` iterations, `SecureRandom` 16-byte salt, constant-time `MessageDigest.isEqual` verification)
  - Automatic one-time migration of legacy plaintext `users.txt` entries on successful login
  - Duplicate active session rejection and sender-spoofing prevention (server binds sender to the authenticated session)
- **Real-Time Messaging**
  - Global `#All` group chat room and private one-to-one direct messages
  - Server-assigned `HH:mm` timestamps and live typing indicators with inactivity timeout
  - Persistent message history (`history.log`) replayed on reconnect (`#All` and the user's DMs)
  - Injection-safe wire protocol: pipe-delimited frames with Base64-encoded text and binary payloads (safe for Unicode, colons, pipes, commas, and newlines)
- **Server-Relayed File Transfer**
  - Works directly from a DM **or** from `#All` (prompts you to pick a specific user or broadcast to everyone online)
  - Chunked Base64 streaming through the server (`FILE_OFFER` → `FILE_RESP` → `FILE_CHUNK`* → `FILE_END`), working on localhost and across NATs/firewalls without opening extra listening ports
  - Incoming Accept/Decline dialog, `Save As` chooser, filename path-traversal sanitization, and `25 MB` max size guard
- **Dark-Themed Pure-Java Swing GUI**
  - Slate/Indigo UI built solely with standard `javax.swing`
  - Sidebar with `#All`, live online user list, and unread message counters
  - Per-conversation message views rendered via `StyledDocument`
  - Configurable server host/port, Enter-to-send, off-EDT networking, and clean logout/reconnect
- **Full CLI Client**
  - Supports `#All`, `@username <message>` DMs, `/users`, and `/quit`

---

## Key Java Concepts Demonstrated

| Area | Implementation |
|---|---|
| **Networking** | `ServerSocket`, `Socket`, line-framed custom TCP protocol, server-side file relay |
| **Concurrency** | `ExecutorService` thread pool, `ConcurrentHashMap`, synchronized socket writes, Swing EDT safety (`SwingUtilities.invokeLater`) |
| **Security** | `PBKDF2WithHmacSHA256`, `SecureRandom`, constant-time comparison, path-traversal sanitization |
| **I/O & Persistence** | `java.nio.file.Files`, atomic file writes with fallback, buffered chunked file streaming, Base64 encoding |
| **Desktop UI** | Swing `StyledDocument`, custom `ListCellRenderer`, `DocumentListener`, Swing `Timer`, `JFileChooser` |
| **CI / Quality** | GitHub Actions workflow compiling with `-Xlint:all -Werror` on JDK 17 and 21 |

---

## Architecture

```mermaid
flowchart LR
    LoginGUI["LoginGUI (Swing)"] -->|AUTH / Socket| Server["Server (ExecutorService)"]
    ChatGUI["ChatGUI (Swing)"] <-->|Framed TCP Protocol| Server
    Client["Client (CLI)"] <-->|Framed TCP Protocol| Server
    Server --> Handler["ClientHandler (Runnable)"]
    Server --> UserStore["UserStore + PasswordHasher"]
    Server --> HistoryStore["HistoryStore (history.log)"]
    UserStore --> UsersFile["users.txt"]
```

### Project Structure

```text
EchoChat/
├── .github/workflows/ci.yml   # GitHub Actions build check (JDK 17 & 21)
├── src/com/echochat/
│   ├── Protocol.java          # Wire protocol constants, Base64 & validation helpers
│   ├── PasswordHasher.java    # PBKDF2WithHmacSHA256 hashing & constant-time verify
│   ├── UserStore.java         # Thread-safe server-side user store (users.txt)
│   ├── HistoryStore.java      # Persistent append-only chat history (history.log)
│   ├── FileTransfer.java      # Chunk limits, path-traversal sanitization & size formatting
│   ├── Server.java            # TCP server with thread pool & file-relay routing
│   ├── ClientHandler.java     # Per-client auth handshake & command dispatcher
│   ├── LoginGUI.java          # Swing sign-in / registration UI (host & port config)
│   ├── ChatGUI.java           # Swing chat UI (rooms, DMs, typing, file transfer)
│   └── Client.java            # Command-line chat client
├── .gitattributes
├── .gitignore
├── LICENSE
└── README.md
```

---

## Wire Protocol

Frames are single-line strings separated by `|`, with arbitrary text and binary payloads Base64-encoded:

| Direction | Frame |
|---|---|
| Client → Server | `AUTH\|LOGIN\|<username>\|<passwordB64>` |
| Client → Server | `AUTH\|REGISTER\|<username>\|<passwordB64>` |
| Server → Client | `AUTH_OK\|<canonicalUsername>` or `AUTH_ERR\|<reason>` |
| Server → Client | `USERS\|<u1>,<u2>,...` |
| Client → Server | `MSG\|<target>\|<textB64>` (`#All` or username) |
| Server → Client | `MSG\|<id>\|<target>\|<sender>\|<HH:mm>\|<textB64>` |
| Bidirectional | `TYPING\|<target>\|...\|<true\|false>` |
| Server → Client | `SYS\|<HH:mm>\|<textB64>` |
| File Relay | `FILE_OFFER`, `FILE_RESP` (`ACCEPT`/`REJECT`), `FILE_CHUNK`, `FILE_END` |
| Client → Server | `LOGOUT` |

---

## Getting Started

### Prerequisites
- **JDK 17 or higher** (no Maven, Gradle, or external JARs required)

### 1. Compile

**Windows (PowerShell):**
```powershell
javac -encoding UTF-8 -Xlint:all -d bin src\com\echochat\*.java
```

**macOS / Linux:**
```bash
javac -encoding UTF-8 -Xlint:all -d bin src/com/echochat/*.java
```

### 2. Start the Server
```bash
java -cp bin com.echochat.Server
# Or specify a custom port:
java -cp bin com.echochat.Server 12345
```

### 3. Launch GUI Clients
Open two or more terminals to chat and transfer files between accounts:
```bash
java -cp bin com.echochat.LoginGUI
# Optional default host and port:
java -cp bin com.echochat.LoginGUI 127.0.0.1 12345
```

### 4. Launch CLI Client (Optional)
```bash
java -cp bin com.echochat.Client localhost 12345
```

### 5. Package as Runnable JARs (Optional)
```bash
jar --create --file EchoChat-Server.jar --main-class com.echochat.Server -C bin .
jar --create --file EchoChat-Client.jar --main-class com.echochat.LoginGUI -C bin .
```

---

## Security Notes

- Passwords are stored on the server as salted `PBKDF2WithHmacSHA256` hashes — never commit `users.txt` or `history.log` (both are ignored in `.gitignore`).
- Transport is plain TCP for simplicity; for deployment over public networks, replace `ServerSocket`/`Socket` with `SSLServerSocket`/`SSLSocket` configured with a TLS keystore.

---

## Roadmap

- Optional TLS transport (`SSLServerSocket` / `SSLSocket`)
- Transfer progress bar and cancellation button in `ChatGUI`
- Read receipts and message search

---

## Screenshots

### Sign In & Registration (`LoginGUI`)
![EchoChat Sign In](docs/login.png)

### Group Chat with Unread Badges & Typing Indicator (`ChatGUI`)
![EchoChat Group Chat](docs/chat.png)

### Direct Message View (`ChatGUI`)
![EchoChat Direct Message](docs/chat-dm.png)

---

## Contributing

Contributions are welcome! To propose a change:

1. Fork the repository and create a feature branch:
   ```bash
   git checkout -b feature/your-feature
   ```
2. Make your changes and verify the strict build passes:
   ```bash
   javac -encoding UTF-8 -Xlint:all -Werror -d bin src/com/echochat/*.java
   ```
3. Commit, push, and open a Pull Request:
   ```bash
   git commit -m "Describe your change"
   git push origin feature/your-feature
   ```

---

## Author & Attribution

- **Shreya R** — Creator & Original Author ([@shreyar29](https://github.com/shreyar29))
- Built with pure Java (JDK 17+ standard library) — zero external dependencies.

---

## License

This project is licensed under the [MIT License](LICENSE).

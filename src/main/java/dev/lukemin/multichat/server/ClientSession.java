package dev.lukemin.multichat.server;

import dev.lukemin.multichat.protocol.Message;
import dev.lukemin.multichat.protocol.MessageCodec;
import dev.lukemin.multichat.protocol.MessageType;
import dev.lukemin.multichat.util.Log;

import java.io.IOException;
import java.net.Socket;
import java.util.Optional;

final class ClientSession implements Runnable {
    // Characters that show nothing on the screen. Java takes the last ones for letters or marks, like the Hangul filler U+3164.
    private static final String INVISIBLE =
            "\\p{Cc}\\p{Cf}\\u034f\\u115f\\u1160\\u17b4\\u17b5\\u180b-\\u180f\\u2800\\u3164"
                    + "\\ufe00-\\ufe0f\\uffa0\\x{e0100}-\\x{e01ef}";
    // A terminal turns an arrow key into ESC [ A and the like. The last letter is missing if the person erased it.
    private static final String ARROW_KEY = "\\u001b(\\[[0-9;]*[A-Za-z~]?)?";

    private final ChatServer server;
    private final Socket socket;
    private volatile String nickname = "anonymous";
    private volatile boolean registered;
    // 0 while nothing is being sent.
    private volatile long sendStartedAt;

    ClientSession(ChatServer server, Socket socket) {
        this.server = server;
        this.socket = socket;
    }

    String nickname() {
        return nickname;
    }

    @Override
    public void run() {
        try (socket) {
            socket.setTcpNoDelay(true);
            // Every client sends JOIN right away, so do not keep a thread for someone who says nothing.
            socket.setSoTimeout(server.silenceLimitMillis());
            Message firstMessage = MessageCodec.read(socket.getInputStream());
            if (firstMessage == null || firstMessage.type() != MessageType.JOIN || firstMessage.sender().isBlank()) {
                sendError("JOIN message with a nickname is required");
                return;
            }

            nickname = sanitizeNickname(firstMessage.sender());
            if (!server.register(this)) {
                Log.info("REJECT", nickname + " is already in use, asked by " + socket.getRemoteSocketAddress());
                sendError("nickname " + nickname + " is already in use");
                return;
            }
            registered = true;
            socket.setSoTimeout(0);
            Log.info("JOIN", nickname + " joined from " + socket.getRemoteSocketAddress());
            server.broadcastSystem(nickname + " joined the chat");

            Message message;
            while ((message = MessageCodec.read(socket.getInputStream())) != null) {
                if (message.type() == MessageType.LEAVE) {
                    break;
                }
                if (message.type() == MessageType.CHAT) {
                    if (message.body().isBlank()) {
                        // This client keeps sending empty messages, so from now on silence means it is gone.
                        // Older clients never send one. They may be idle for as long as they like.
                        socket.setSoTimeout(server.silenceLimitMillis());
                    } else {
                        handleText(message.body());
                    }
                }
            }
        } catch (IOException exception) {
            Log.error("SESSION", "connection lost for " + nickname, exception);
        } finally {
            if (registered) {
                server.unregister(this);
                Log.info("LEAVE", nickname + " left");
                server.broadcastSystem(nickname + " left the chat");
            }
        }
    }

    private void handleText(String typed) throws IOException {
        // An arrow key would hide the "/" of a whisper and move the cursor on the screens of others.
        String text = typed.replaceAll(ARROW_KEY, "");
        if (text.isBlank()) {
            return;
        }

        // trim() keeps wide spaces and invisible characters, and then a whisper would not start with "/".
        String[] words = text.replaceFirst("(?U)^[\\s\\p{C}" + INVISIBLE + "]+", "").trim().split("(?U)\\s+", 3);
        if (words[0].equalsIgnoreCase("/users")) {
            send(new Message(MessageType.SYSTEM, "server", "connected users: "
                    + String.join(", ", server.connectedNicknames())));
        } else if (words[0].equalsIgnoreCase("/whisper")) {
            whisper(words);
        } else if (words[0].startsWith("/") || words[0].startsWith("\uff0f")) {
            // Do not show it to everyone, because it may be a mistyped /whisper. U+FF0F is the full-width slash.
            sendError("unknown command, use /users, /whisper or /quit");
        } else {
            Message chat = new Message(MessageType.CHAT, nickname, text);
            // Adding the nickname can push a message over the limit even though it arrived whole.
            if (MessageCodec.fits(chat)) {
                server.broadcast(chat);
            } else {
                sendError("message is too long");
            }
        }
    }

    // words holds "/whisper", the nickname and the message.
    private void whisper(String[] words) throws IOException {
        if (words.length < 3 || words[2].isEmpty()) {
            sendError("usage: /whisper <nickname> <message>");
            return;
        }

        String target = words[1];
        Message whisper = new Message(MessageType.SYSTEM, "server",
                "whisper from " + nickname + " to " + target + ": " + words[2]);
        if (!MessageCodec.fits(whisper)) {
            sendError("message is too long");
        } else if (server.sendTo(target, whisper)) {
            send(whisper);
        } else {
            sendError(target + " is not connected");
        }
    }

    private void sendError(String body) throws IOException {
        send(new Message(MessageType.ERROR, "server", body));
    }

    synchronized void send(Message message) throws IOException {
        sendStartedAt = System.nanoTime();
        try {
            MessageCodec.write(socket.getOutputStream(), message);
        } finally {
            sendStartedAt = 0;
        }
    }

    // Not synchronized, because send() holds the lock while it is stuck. Closing the socket makes send() fail.
    void closeIfStuck(int limitMillis) {
        long startedAt = sendStartedAt;
        if (startedAt == 0 || System.nanoTime() - startedAt < limitMillis * 1_000_000L) {
            return;
        }
        Log.info("STUCK", nickname + " did not take a message within " + limitMillis + "ms");
        try {
            socket.close();
        } catch (IOException exception) {
            Log.error("STUCK", "could not close the connection of " + nickname, exception);
        }
    }

    private String sanitizeNickname(String rawNickname) {
        return Optional.ofNullable(rawNickname)
                // Invisible characters make two nicknames look the same, and ESC controls the terminal of others.
                .map(value -> value.replaceAll("(?U)[" + INVISIBLE + "&&[^\\s]]", ""))
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .map(value -> value.replaceAll("(?U)\\s+", "_"))
                .map(value -> value.length() > 24 ? value.substring(0, cutAt(value)) : value)
                .orElse("anonymous");
    }

    // An emoji takes two chars, so step back if the limit falls in the middle of one.
    private int cutAt(String value) {
        return Character.isHighSurrogate(value.charAt(23)) ? 23 : 24;
    }
}

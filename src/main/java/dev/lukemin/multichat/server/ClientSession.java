package dev.lukemin.multichat.server;

import dev.lukemin.multichat.protocol.Message;
import dev.lukemin.multichat.protocol.MessageCodec;
import dev.lukemin.multichat.protocol.MessageType;
import dev.lukemin.multichat.util.Log;

import java.io.IOException;
import java.net.Socket;
import java.util.Optional;

final class ClientSession implements Runnable {
    private final ChatServer server;
    private final Socket socket;
    private volatile String nickname = "anonymous";
    private volatile boolean registered;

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

    private void handleText(String text) throws IOException {
        String[] words = text.trim().split("\\s+", 3);
        if (words[0].equalsIgnoreCase("/users")) {
            send(new Message(MessageType.SYSTEM, "server", "connected users: "
                    + String.join(", ", server.connectedNicknames())));
        } else if (words[0].equalsIgnoreCase("/whisper")) {
            whisper(words);
        } else if (words[0].startsWith("/")) {
            // Do not show it to everyone, because it may be a mistyped /whisper.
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
        if (words.length < 3) {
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
        MessageCodec.write(socket.getOutputStream(), message);
    }

    private String sanitizeNickname(String rawNickname) {
        return Optional.ofNullable(rawNickname)
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .map(value -> value.replaceAll("\\s+", "_"))
                .map(value -> value.length() > 24 ? value.substring(0, 24) : value)
                .orElse("anonymous");
    }
}

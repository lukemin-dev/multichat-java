package dev.lukemin.multichat.client;

import dev.lukemin.multichat.protocol.Message;
import dev.lukemin.multichat.protocol.MessageCodec;
import dev.lukemin.multichat.protocol.MessageType;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

public final class ChatClient {
    private static final String DEFAULT_HOST = "127.0.0.1";
    private static final int DEFAULT_PORT = 5000;
    private static final int HEARTBEAT_INTERVAL_MILLIS = 10_000;

    private static volatile boolean leaving;

    private ChatClient() {
    }

    public static void main(String[] args) throws IOException {
        String host = args.length > 0 ? args[0] : DEFAULT_HOST;
        int port = args.length > 1 ? Integer.parseInt(args[1]) : DEFAULT_PORT;
        String nickname = args.length > 2 ? args[2] : System.getProperty("user.name", "guest");

        try (Socket socket = new Socket(host, port);
             BufferedReader console = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            socket.setTcpNoDelay(true);
            send(socket, new Message(MessageType.JOIN, nickname, ""));

            // The first reply tells whether the server let us in, so wait for it before reading the keyboard.
            Message reply = MessageCodec.read(socket.getInputStream());
            if (reply == null) {
                System.out.println("Disconnected from server.");
                return;
            }
            if (reply.type() == MessageType.ERROR) {
                print(reply);
                return;
            }

            System.out.println("Connected as " + nickname + ". Type /quit to leave.");
            print(reply);

            Thread receiver = new Thread(() -> receiveLoop(socket), "chat-client-receiver");
            receiver.setDaemon(true);
            receiver.start();

            Thread heartbeat = new Thread(() -> heartbeatLoop(socket), "chat-client-heartbeat");
            heartbeat.setDaemon(true);
            heartbeat.start();

            String line;
            while ((line = console.readLine()) != null) {
                if (line.trim().equalsIgnoreCase("/quit")) {
                    leaving = true;
                    send(socket, new Message(MessageType.LEAVE, nickname, "bye"));
                    break;
                }
                if (!line.isBlank()) {
                    Message message = new Message(MessageType.CHAT, nickname, line);
                    if (MessageCodec.fits(message)) {
                        send(socket, message);
                    } else {
                        System.out.println("! message is too long");
                    }
                }
            }
        }
    }

    private static void receiveLoop(Socket socket) {
        try {
            Message message;
            while ((message = MessageCodec.read(socket.getInputStream())) != null) {
                print(message);
            }
        } catch (IOException exception) {
            // Handled below, just like a server that hangs up normally.
        }
        if (leaving) {
            return;
        }
        System.out.println("Disconnected from server.");
        // The main thread may be waiting for input that can no longer be sent.
        System.exit(0);
    }

    // Tells the server that we are still here even if nobody types.
    // Every version of the server ignores an empty CHAT, but an unknown message type makes older ones hang up.
    private static void heartbeatLoop(Socket socket) {
        try {
            while (true) {
                send(socket, new Message(MessageType.CHAT, "", ""));
                Thread.sleep(HEARTBEAT_INTERVAL_MILLIS);
            }
        } catch (IOException | InterruptedException exception) {
            // receiveLoop notices the lost connection as well and tells the user.
        }
    }

    // The keyboard and the heartbeat come from two threads, so only one message may be written at a time.
    private static synchronized void send(Socket socket, Message message) throws IOException {
        MessageCodec.write(socket.getOutputStream(), message);
    }

    private static void print(Message message) {
        if (message.type() == MessageType.SYSTEM) {
            System.out.println("* " + message.body());
        } else if (message.type() == MessageType.ERROR) {
            System.out.println("! " + message.body());
        } else if (message.type() == MessageType.CHAT) {
            System.out.println(message.sender() + ": " + message.body());
        }
    }
}


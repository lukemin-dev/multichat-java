package dev.lukemin.multichat.server;

import dev.lukemin.multichat.protocol.Message;
import dev.lukemin.multichat.protocol.MessageType;
import dev.lukemin.multichat.util.Log;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ChatServer implements AutoCloseable {
    private static final int DEFAULT_PORT = 5000;
    // Clients send an empty message every 10 seconds, so after half a minute of silence nobody is there any more.
    private static final int SILENCE_LIMIT_MILLIS = 30_000;

    private final ServerSocket serverSocket;
    private final int silenceLimitMillis;
    private final Map<String, ClientSession> sessions = new ConcurrentHashMap<>();
    private final ExecutorService clientPool = Executors.newCachedThreadPool();

    public ChatServer(int port) throws IOException {
        this(port, SILENCE_LIMIT_MILLIS);
    }

    ChatServer(int port, int silenceLimitMillis) throws IOException {
        this.serverSocket = new ServerSocket(port);
        this.silenceLimitMillis = silenceLimitMillis;
    }

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PORT;
        new ChatServer(port).start();
    }

    // With port 0 the operating system picks a free port, so ask the socket which one it got.
    public int port() {
        return serverSocket.getLocalPort();
    }

    int silenceLimitMillis() {
        return silenceLimitMillis;
    }

    public void start() throws IOException {
        Log.info("START", "chat server listening on port " + port());
        try {
            while (true) {
                Socket socket = serverSocket.accept();
                socket.setTcpNoDelay(true);
                clientPool.submit(new ClientSession(this, socket));
            }
        } catch (SocketException exception) {
            // close() makes accept() fail, which is how the loop ends.
            if (!serverSocket.isClosed()) {
                throw exception;
            }
        } finally {
            close();
        }
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
        clientPool.shutdownNow();
    }

    // putIfAbsent looks and adds in one step, so two people joining at once cannot both get the nickname.
    boolean register(ClientSession session) {
        return sessions.putIfAbsent(session.nickname(), session) == null;
    }

    void unregister(ClientSession session) {
        sessions.remove(session.nickname(), session);
    }

    void broadcastSystem(String body) {
        broadcast(new Message(MessageType.SYSTEM, "server", body));
    }

    List<String> connectedNicknames() {
        return sessions.keySet().stream()
                .sorted()
                .toList();
    }

    void broadcast(Message message) {
        for (ClientSession session : sessions.values()) {
            deliver(session, message);
        }
    }

    // Returns false if nobody with that nickname could be reached.
    boolean sendTo(String nickname, Message message) {
        ClientSession session = sessions.get(nickname);
        return session != null && deliver(session, message);
    }

    private boolean deliver(ClientSession session, Message message) {
        try {
            session.send(message);
            return true;
        } catch (IOException exception) {
            Log.error("SEND", "failed to send message to " + session.nickname(), exception);
            unregister(session);
            return false;
        }
    }
}

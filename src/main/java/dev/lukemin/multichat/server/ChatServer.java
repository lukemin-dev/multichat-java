package dev.lukemin.multichat.server;

import dev.lukemin.multichat.protocol.Message;
import dev.lukemin.multichat.protocol.MessageCodec;
import dev.lukemin.multichat.protocol.MessageType;
import dev.lukemin.multichat.util.Log;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

public final class ChatServer implements AutoCloseable {
    private static final int DEFAULT_PORT = 5000;
    // Clients send an empty message every 10 seconds, so after half a minute of silence nobody is there any more.
    private static final int SILENCE_LIMIT_MILLIS = 30_000;
    private static final int ACCEPT_RETRY_MILLIS = 1_000;
    private static final int SEND_LIMIT_MILLIS = 5_000;
    private static final int SEND_CHECK_MILLIS = 1_000;

    private final ServerSocket serverSocket;
    private final int silenceLimitMillis;
    private final Map<String, ClientSession> sessions = new ConcurrentHashMap<>();
    private final ExecutorService clientPool;
    private final ScheduledExecutorService sendCheck = Executors.newSingleThreadScheduledExecutor();

    public ChatServer(int port) throws IOException {
        this(port, SILENCE_LIMIT_MILLIS);
    }

    ChatServer(int port, int silenceLimitMillis) throws IOException {
        this(port, silenceLimitMillis, Executors.defaultThreadFactory());
    }

    ChatServer(int port, int silenceLimitMillis, ThreadFactory threads) throws IOException {
        this.serverSocket = new ServerSocket(port);
        this.silenceLimitMillis = silenceLimitMillis;
        this.clientPool = Executors.newCachedThreadPool(threads);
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
        // Java prepares a class when it is first used. With too many open files that fails, and it never tries again.
        // So use a message and close a socket once now, because every connection needs both.
        MessageCodec.fits(new Message(MessageType.SYSTEM, "server", ""));
        new ServerSocket(0).close();
        sendCheck.scheduleWithFixedDelay(this::closeStuckSessions,
                SEND_CHECK_MILLIS, SEND_CHECK_MILLIS, TimeUnit.MILLISECONDS);

        Log.info("START", "chat server listening on port " + port());
        try {
            // close() makes accept() fail, which is how the loop ends.
            while (!serverSocket.isClosed()) {
                acceptOne();
            }
        } finally {
            close();
        }
    }

    private void acceptOne() {
        try {
            Socket socket = serverSocket.accept();
            try {
                clientPool.submit(new ClientSession(this, socket));
            } catch (OutOfMemoryError error) {
                // Java throws this when no more threads can be started. Turn away only this one person.
                socket.close();
                throw new IOException("no thread for a new connection", error);
            }
        } catch (IOException exception) {
            if (serverSocket.isClosed()) {
                return;
            }
            // For example too many open files. The people who are already here can still chat, so keep going.
            Log.error("ACCEPT", "could not accept a connection", exception);
            pauseBeforeRetry();
        }
    }

    // The cause rarely goes away at once, and trying without a pause would only fill the log.
    private void pauseBeforeRetry() {
        try {
            Thread.sleep(ACCEPT_RETRY_MILLIS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
        clientPool.shutdownNow();
        sendCheck.shutdownNow();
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

    // Sending waits for the person to read, so someone who never reads would stop the chat for everyone.
    private void closeStuckSessions() {
        for (ClientSession session : sessions.values()) {
            session.closeIfStuck(SEND_LIMIT_MILLIS);
        }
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

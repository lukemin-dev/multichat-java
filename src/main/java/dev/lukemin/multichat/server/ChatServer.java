package dev.lukemin.multichat.server;

import dev.lukemin.multichat.protocol.Message;
import dev.lukemin.multichat.protocol.MessageType;
import dev.lukemin.multichat.util.Log;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ChatServer implements AutoCloseable {
    private static final int DEFAULT_PORT = 5000;

    private final ServerSocket serverSocket;
    private final Set<ClientSession> sessions = ConcurrentHashMap.newKeySet();
    private final ExecutorService clientPool = Executors.newCachedThreadPool();

    public ChatServer(int port) throws IOException {
        this.serverSocket = new ServerSocket(port);
    }

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PORT;
        new ChatServer(port).start();
    }

    // With port 0 the operating system picks a free port, so ask the socket which one it got.
    public int port() {
        return serverSocket.getLocalPort();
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

    void register(ClientSession session) {
        sessions.add(session);
    }

    void unregister(ClientSession session) {
        sessions.remove(session);
    }

    void broadcastSystem(String body) {
        broadcast(new Message(MessageType.SYSTEM, "server", body));
    }

    List<String> connectedNicknames() {
        return sessions.stream()
                .map(ClientSession::nickname)
                .sorted()
                .toList();
    }

    void broadcast(Message message) {
        for (ClientSession session : sessions) {
            try {
                session.send(message);
            } catch (IOException exception) {
                Log.error("BROADCAST", "failed to send message to " + session.nickname(), exception);
                unregister(session);
            }
        }
    }
}

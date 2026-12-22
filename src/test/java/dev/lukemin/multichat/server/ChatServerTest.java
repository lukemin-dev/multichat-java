package dev.lukemin.multichat.server;

import dev.lukemin.multichat.protocol.Message;
import dev.lukemin.multichat.protocol.MessageCodec;
import dev.lukemin.multichat.protocol.MessageType;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.Socket;

public final class ChatServerTest {
    private static final int TIMEOUT_MILLIS = 5_000;

    private ChatServerTest() {
    }

    public static void main(String[] args) throws IOException {
        withServer(ChatServerTest::messagesReachEveryone);
        withServer(ChatServerTest::longMessageArrivesWhole);
        withServer(ChatServerTest::usersCommandAnswersOnlyTheAsker);
        withServer(ChatServerTest::leavingIsAnnounced);
        withServer(ChatServerTest::lostConnectionIsAnnounced);
        withServer(ChatServerTest::firstMessageMustBeJoin);
        System.out.println("ChatServerTest passed");
    }

    private static void messagesReachEveryone(int port) throws IOException {
        try (TestClient gyumin = TestClient.join(port, "gyumin");
             TestClient guest = TestClient.join(port, "guest")) {
            gyumin.expect(MessageType.SYSTEM, "server", "guest joined the chat");

            gyumin.say("hello");
            gyumin.expect(MessageType.CHAT, "gyumin", "hello");
            guest.expect(MessageType.CHAT, "gyumin", "hello");

            guest.say("안녕하세요");
            gyumin.expect(MessageType.CHAT, "guest", "안녕하세요");
            guest.expect(MessageType.CHAT, "guest", "안녕하세요");
        }
    }

    private static void longMessageArrivesWhole(int port) throws IOException {
        try (TestClient gyumin = TestClient.join(port, "gyumin");
             TestClient guest = TestClient.join(port, "guest")) {
            String longText = "가나다라".repeat(3_000);

            gyumin.say(longText);
            gyumin.say("next");

            guest.expect(MessageType.CHAT, "gyumin", longText);
            guest.expect(MessageType.CHAT, "gyumin", "next");
        }
    }

    private static void usersCommandAnswersOnlyTheAsker(int port) throws IOException {
        try (TestClient gyumin = TestClient.join(port, "gyumin");
             TestClient guest = TestClient.join(port, "guest")) {
            gyumin.expect(MessageType.SYSTEM, "server", "guest joined the chat");

            guest.say("/users");
            guest.expect(MessageType.SYSTEM, "server", "connected users: guest, gyumin");

            // The next thing gyumin sees is this message, so the list did not go to gyumin.
            guest.say("done");
            gyumin.expect(MessageType.CHAT, "guest", "done");
        }
    }

    private static void leavingIsAnnounced(int port) throws IOException {
        try (TestClient gyumin = TestClient.join(port, "gyumin");
             TestClient guest = TestClient.join(port, "guest")) {
            gyumin.expect(MessageType.SYSTEM, "server", "guest joined the chat");

            guest.send(MessageType.LEAVE, "bye");
            gyumin.expect(MessageType.SYSTEM, "server", "guest left the chat");

            gyumin.say("/users");
            gyumin.expect(MessageType.SYSTEM, "server", "connected users: gyumin");
        }
    }

    private static void lostConnectionIsAnnounced(int port) throws IOException {
        try (TestClient gyumin = TestClient.join(port, "gyumin")) {
            TestClient.join(port, "guest").close();

            gyumin.expect(MessageType.SYSTEM, "server", "guest joined the chat");
            gyumin.expect(MessageType.SYSTEM, "server", "guest left the chat");
        }
    }

    private static void firstMessageMustBeJoin(int port) throws IOException {
        try (TestClient stranger = new TestClient(port, "stranger")) {
            stranger.say("hello");

            stranger.expect(MessageType.ERROR, "server", "JOIN message with a nickname is required");
            stranger.expectDisconnect();
        }
    }

    // Each test gets its own server on a free port, so nobody from an earlier test is still connected.
    private static void withServer(ServerTest test) throws IOException {
        try (ChatServer server = new ChatServer(0)) {
            new Thread(() -> {
                try {
                    server.start();
                } catch (IOException exception) {
                    throw new UncheckedIOException(exception);
                }
            }, "chat-server").start();
            test.run(server.port());
        }
    }

    private interface ServerTest {
        void run(int port) throws IOException;
    }

    private static final class TestClient implements AutoCloseable {
        private final Socket socket;
        private final String nickname;

        TestClient(int port, String nickname) throws IOException {
            this.nickname = nickname;
            this.socket = new Socket(InetAddress.getLoopbackAddress(), port);
            // A message that never comes should fail the test, not hang it.
            this.socket.setSoTimeout(TIMEOUT_MILLIS);
        }

        static TestClient join(int port, String nickname) throws IOException {
            TestClient client = new TestClient(port, nickname);
            client.send(MessageType.JOIN, "");
            client.expect(MessageType.SYSTEM, "server", nickname + " joined the chat");
            return client;
        }

        void say(String text) throws IOException {
            send(MessageType.CHAT, text);
        }

        void send(MessageType type, String body) throws IOException {
            MessageCodec.write(socket.getOutputStream(), new Message(type, nickname, body));
        }

        void expect(MessageType type, String sender, String body) throws IOException {
            Message message = MessageCodec.read(socket.getInputStream());
            String expected = new Message(type, sender, body).toString();
            if (message == null || !expected.equals(message.toString())) {
                throw new AssertionError(nickname + " expected <" + expected + "> but got <" + message + ">");
            }
        }

        void expectDisconnect() throws IOException {
            Message message = MessageCodec.read(socket.getInputStream());
            if (message != null) {
                throw new AssertionError(nickname + " expected the server to hang up but got <" + message + ">");
            }
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }
}

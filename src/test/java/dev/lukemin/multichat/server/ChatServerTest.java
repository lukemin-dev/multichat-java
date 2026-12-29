package dev.lukemin.multichat.server;

import dev.lukemin.multichat.client.ChatClient;
import dev.lukemin.multichat.protocol.Message;
import dev.lukemin.multichat.protocol.MessageCodec;
import dev.lukemin.multichat.protocol.MessageType;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class ChatServerTest {
    private static final int TIMEOUT_MILLIS = 20_000;

    private ChatServerTest() {
    }

    public static void main(String[] args) throws Exception {
        withServer(ChatServerTest::messagesReachEveryone);
        withServer(ChatServerTest::longMessageArrivesWhole);
        withServer(ChatServerTest::tooLongMessageDropsNobody);
        withServer(ChatServerTest::usersCommandAnswersOnlyTheAsker);
        withServer(ChatServerTest::whisperIsSeenByTwoPeopleOnly);
        withServer(ChatServerTest::whisperThatCannotBeSentIsExplained);
        withServer(ChatServerTest::mistypedCommandIsNotShownToOthers);
        withServer(ChatServerTest::leavingIsAnnounced);
        withServer(ChatServerTest::lostConnectionIsAnnounced);
        withServer(ChatServerTest::firstMessageMustBeJoin);
        withServer(ChatServerTest::nicknameInUseIsRejected);
        withServer(ChatServerTest::sameNicknameAfterCleanupIsRejected);
        withServer(ChatServerTest::nicknameIsFreeAgainAfterLeaving);
        nicknameIsNeverSharedByTwo();
        withServer(ChatServerTest::rejectedClientProgramStops);
        withServer(ChatServerTest::tooLongLineDoesNotStopTheClientProgram);
        clientProgramSendsHeartbeatAndStopsWhenDisconnected();
        withServer(new ChatServer(0, 1_000), ChatServerTest::onlyTheVanishedPersonIsDropped);
        serverProgramSurvivesTooManyConnections();
        withServer(ChatServerTest::commandAfterInvisibleCharactersIsNotShownToOthers);
        withServer(ChatServerTest::arrowKeysAreNotShownToOthers);
        withServer(ChatServerTest::nicknameHasNoInvisibleOrBrokenCharacters);
        withServer(new ChatServer(0, 1_000), ChatServerTest::strangerWhoNeverJoinsIsDropped);
        serverSurvivesRunningOutOfThreads();
        withServer(ChatServerTest::personWhoStopsReadingDoesNotBlockTheOthers);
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

    private static void tooLongMessageDropsNobody(int port) throws IOException {
        try (TestClient gyumin = TestClient.join(port, "gyumin");
             TestClient guest = TestClient.join(port, "guest")) {
            gyumin.expect(MessageType.SYSTEM, "server", "guest joined the chat");

            // Without a sender this just fits into a frame, but the server adds the nickname.
            String tooLong = "a".repeat(49_146);
            MessageCodec.write(gyumin.socket.getOutputStream(), new Message(MessageType.CHAT, "", tooLong));
            gyumin.expect(MessageType.ERROR, "server", "message is too long");

            gyumin.say("hello");
            guest.expect(MessageType.CHAT, "gyumin", "hello");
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

    private static void whisperIsSeenByTwoPeopleOnly(int port) throws IOException {
        try (TestClient gyumin = TestClient.join(port, "gyumin");
             TestClient guest = TestClient.join(port, "guest");
             TestClient other = TestClient.join(port, "other")) {
            gyumin.expect(MessageType.SYSTEM, "server", "guest joined the chat");
            gyumin.expect(MessageType.SYSTEM, "server", "other joined the chat");
            guest.expect(MessageType.SYSTEM, "server", "other joined the chat");

            gyumin.say("/whisper guest 둘만  아는 얘기");
            guest.expect(MessageType.SYSTEM, "server", "whisper from gyumin to guest: 둘만  아는 얘기");
            gyumin.expect(MessageType.SYSTEM, "server", "whisper from gyumin to guest: 둘만  아는 얘기");

            // The next thing the third person sees is this message, so the whisper did not go there.
            gyumin.say("done");
            other.expect(MessageType.CHAT, "gyumin", "done");
        }
    }

    private static void whisperThatCannotBeSentIsExplained(int port) throws IOException {
        try (TestClient gyumin = TestClient.join(port, "gyumin");
             TestClient guest = TestClient.join(port, "guest")) {
            gyumin.expect(MessageType.SYSTEM, "server", "guest joined the chat");

            for (String noMessage : new String[] {"/whisper", "/whisper guest", "/whisper guest   ", "/whisper guest\u3000"}) {
                gyumin.say(noMessage);
                gyumin.expect(MessageType.ERROR, "server", "usage: /whisper <nickname> <message>");
            }
            gyumin.say("/whisper nobody hi");
            gyumin.expect(MessageType.ERROR, "server", "nobody is not connected");
            // This line just fits into a frame, but not once the server has added both nicknames.
            gyumin.say("/whisper guest " + "a".repeat(49_120));
            gyumin.expect(MessageType.ERROR, "server", "message is too long");

            // None of this reached the other person, who is still connected.
            gyumin.say("done");
            guest.expect(MessageType.CHAT, "gyumin", "done");
        }
    }

    private static void mistypedCommandIsNotShownToOthers(int port) throws IOException {
        try (TestClient gyumin = TestClient.join(port, "gyumin");
             TestClient guest = TestClient.join(port, "guest")) {
            gyumin.expect(MessageType.SYSTEM, "server", "guest joined the chat");

            // A keyboard in full-width mode types U+FF0F instead of the usual slash.
            for (String mistyped : new String[] {"/wisper guest secret", "\uff0fwhisper guest secret"}) {
                gyumin.say(mistyped);
                gyumin.expect(MessageType.ERROR, "server", "unknown command, use /users, /whisper or /quit");
            }

            gyumin.say("done");
            guest.expect(MessageType.CHAT, "gyumin", "done");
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

    private static void nicknameInUseIsRejected(int port) throws IOException {
        try (TestClient first = TestClient.join(port, "gyumin");
             TestClient second = new TestClient(port, "gyumin")) {
            second.send(MessageType.JOIN, "");
            second.expect(MessageType.ERROR, "server", "nickname gyumin is already in use");
            second.expectDisconnect();

            // Nobody hears about the rejected person, and the first one can still chat.
            first.say("still here");
            first.expect(MessageType.CHAT, "gyumin", "still here");
        }
    }

    private static void sameNicknameAfterCleanupIsRejected(int port) throws IOException {
        String longName = "a".repeat(24);
        try (TestClient spaces = new TestClient(port, "kim lee");
             TestClient underscore = new TestClient(port, " kim_lee ");
             TestClient tooLong = new TestClient(port, longName + "b");
             TestClient alsoTooLong = new TestClient(port, longName + "c")) {
            spaces.send(MessageType.JOIN, "");
            spaces.expect(MessageType.SYSTEM, "server", "kim_lee joined the chat");
            underscore.send(MessageType.JOIN, "");
            underscore.expect(MessageType.ERROR, "server", "nickname kim_lee is already in use");

            tooLong.send(MessageType.JOIN, "");
            tooLong.expect(MessageType.SYSTEM, "server", longName + " joined the chat");
            alsoTooLong.send(MessageType.JOIN, "");
            alsoTooLong.expect(MessageType.ERROR, "server", "nickname " + longName + " is already in use");
        }
    }

    private static void nicknameIsFreeAgainAfterLeaving(int port) throws IOException {
        try (TestClient gyumin = TestClient.join(port, "gyumin")) {
            TestClient.join(port, "guest").close();
            gyumin.expect(MessageType.SYSTEM, "server", "guest joined the chat");
            gyumin.expect(MessageType.SYSTEM, "server", "guest left the chat");

            TestClient.join(port, "guest").close();
            gyumin.expect(MessageType.SYSTEM, "server", "guest joined the chat");
        }
    }

    // Real connections rarely line up closely enough, so two threads fight over one nickname directly.
    private static void nicknameIsNeverSharedByTwo() throws Exception {
        AtomicInteger holders = new AtomicInteger();
        AtomicBoolean shared = new AtomicBoolean();
        try (ChatServer server = new ChatServer(0)) {
            Runnable person = () -> {
                // Before joining, every session is called "anonymous", so both want the same nickname.
                ClientSession session = new ClientSession(server, new Socket());
                for (int i = 0; i < 3_000_000; i++) {
                    if (server.register(session)) {
                        if (holders.incrementAndGet() > 1) {
                            shared.set(true);
                        }
                        holders.decrementAndGet();
                        server.unregister(session);
                    }
                }
            };
            Thread one = new Thread(person);
            Thread two = new Thread(person);
            one.start();
            two.start();
            one.join();
            two.join();
        }
        if (shared.get()) {
            throw new AssertionError("two people had the same nickname at the same time");
        }
    }

    private static void rejectedClientProgramStops(int port) throws Exception {
        try (TestClient gyumin = TestClient.join(port, "gyumin")) {
            Process program = startClientProgram(port, "gyumin");

            String screen = screenAfterStop(program);
            if (!screen.equals("! nickname gyumin is already in use")) {
                throw new AssertionError("unexpected screen: " + screen);
            }
        }
    }

    private static void tooLongLineDoesNotStopTheClientProgram(int port) throws Exception {
        try (TestClient guest = TestClient.join(port, "guest")) {
            Process program = startClientProgram(port, "gyumin");
            try (OutputStream keyboard = program.getOutputStream()) {
                keyboard.write(("a".repeat(50_000) + "\nhello\n").getBytes(StandardCharsets.UTF_8));
            }

            guest.expect(MessageType.SYSTEM, "server", "gyumin joined the chat");
            guest.expect(MessageType.CHAT, "gyumin", "hello");
        }
    }

    private static void onlyTheVanishedPersonIsDropped(int port) throws IOException {
        // Nobody types anything. gyumin sends heartbeats, oldie is an older client that does not know about them,
        // and guest sent one but then vanished with the connection still open.
        try (TestClient gyumin = TestClient.join(port, "gyumin");
             TestClient oldie = TestClient.join(port, "oldie");
             TestClient guest = TestClient.join(port, "guest")) {
            gyumin.keepSendingHeartbeats();
            guest.say("");

            oldie.expect(MessageType.SYSTEM, "server", "guest joined the chat");
            oldie.expect(MessageType.SYSTEM, "server", "guest left the chat");

            // The other two have been here longer than guest, and are still in the chat.
            oldie.say("/users");
            oldie.expect(MessageType.SYSTEM, "server", "connected users: gyumin, oldie");
            gyumin.expect(MessageType.SYSTEM, "server", "oldie joined the chat");
            gyumin.expect(MessageType.SYSTEM, "server", "guest joined the chat");
            gyumin.expect(MessageType.SYSTEM, "server", "guest left the chat");
            TestClient.join(port, "guest").close();
        }
    }

    private static void clientProgramSendsHeartbeatAndStopsWhenDisconnected() throws Exception {
        try (ServerSocket fakeServer = new ServerSocket(0)) {
            fakeServer.setSoTimeout(TIMEOUT_MILLIS);
            Process program = startClientProgram(fakeServer.getLocalPort(), "gyumin");
            try (Socket socket = fakeServer.accept()) {
                socket.setSoTimeout(TIMEOUT_MILLIS);
                MessageCodec.read(socket.getInputStream());
                MessageCodec.write(socket.getOutputStream(), new Message(MessageType.SYSTEM, "server", "welcome"));

                // Nobody types anything, so this comes from the program itself.
                Message heartbeat = MessageCodec.read(socket.getInputStream());
                if (heartbeat == null || heartbeat.type() != MessageType.CHAT || !heartbeat.body().isEmpty()) {
                    throw new AssertionError("expected an empty CHAT but got <" + heartbeat + ">");
                }
            }

            String screen = screenAfterStop(program);
            if (!screen.endsWith("Disconnected from server.")) {
                throw new AssertionError("unexpected screen: " + screen);
            }
        }
    }

    private static void serverProgramSurvivesTooManyConnections() throws Exception {
        // With at most 100 open files, the server cannot accept a crowd of 100.
        Process program = new ProcessBuilder("bash", "-c", "ulimit -n 100; exec \"$@\"", "bash",
                System.getProperty("java.home") + "/bin/java", "-cp", System.getProperty("java.class.path"),
                ChatServer.class.getName(), "0").redirectErrorStream(true).start();
        List<Socket> crowd = new ArrayList<>();
        try (BufferedReader log = new BufferedReader(
                new InputStreamReader(program.getInputStream(), StandardCharsets.UTF_8))) {
            String start = waitForLine(log, "listening on port");
            int port = Integer.parseInt(start.substring(start.lastIndexOf(' ') + 1));

            // The first crowd comes before anyone has joined. Once it is gone, people can join.
            connectCrowd(port, crowd);
            waitForLine(log, "could not accept a connection");
            closeAll(crowd);
            try (TestClient gyumin = TestClient.join(port, "gyumin")) {
                waitForLine(log, "gyumin joined");

                // The second crowd does not disturb the person who is already there.
                connectCrowd(port, crowd);
                waitForLine(log, "could not accept a connection");
                gyumin.say("hello");
                gyumin.expect(MessageType.CHAT, "gyumin", "hello");
            }
        } finally {
            closeAll(crowd);
            program.destroyForcibly();
        }
    }

    // Korean and Japanese keyboards can type a wide space (U+3000), and Option+Space on a Mac types U+00A0.
    private static void commandAfterInvisibleCharactersIsNotShownToOthers(int port) throws IOException {
        try (TestClient gyumin = TestClient.join(port, "gyumin");
             TestClient guest = TestClient.join(port, "guest");
             TestClient other = TestClient.join(port, "other")) {
            guest.expect(MessageType.SYSTEM, "server", "other joined the chat");

            // The Hangul filler U+3164 is a letter to Java, but nobody can see it.
            for (String invisible : new String[] {"\u3000", "\u00a0", "\u200b", " \u3000 ", "\u3164"}) {
                gyumin.say(invisible + "/whisper\u3000guest secret");
                gyumin.say("done");

                other.expect(MessageType.CHAT, "gyumin", "done");
                guest.expect(MessageType.SYSTEM, "server", "whisper from gyumin to guest: secret");
                guest.expect(MessageType.CHAT, "gyumin", "done");
            }
        }
    }

    // A terminal turns the Up key into ESC [ A. Erasing its last letter leaves ESC [ behind.
    private static void arrowKeysAreNotShownToOthers(int port) throws IOException {
        try (TestClient gyumin = TestClient.join(port, "gyumin");
             TestClient guest = TestClient.join(port, "guest");
             TestClient other = TestClient.join(port, "other")) {
            guest.expect(MessageType.SYSTEM, "server", "other joined the chat");

            for (String key : new String[] {"\u001b[A", "\u001b[", "\u001b[3~"}) {
                gyumin.say(key);
                gyumin.say(key + "/whisper guest secret");
                gyumin.say("hel\u001b[Dlo");

                other.expect(MessageType.CHAT, "gyumin", "hello");
                guest.expect(MessageType.SYSTEM, "server", "whisper from gyumin to guest: secret");
                guest.expect(MessageType.CHAT, "gyumin", "hello");
            }
        }
    }

    private static void nicknameHasNoInvisibleOrBrokenCharacters(int port) throws IOException {
        String longName = "a".repeat(23);
        try (TestClient gyumin = TestClient.join(port, "gyumin");
             TestClient lookalike = new TestClient(port, "gyu\u200bmin");
             TestClient filler = new TestClient(port, "gyumin\u3164");
             TestClient selector = new TestClient(port, "gyumin\uDB40\uDD00");
             TestClient wideSpace = new TestClient(port, "kim\u3000lee");
             TestClient escape = new TestClient(port, "red\u001b[31m");
             TestClient emoji = new TestClient(port, longName + "\uD83D\uDE00")) {
            lookalike.send(MessageType.JOIN, "");
            lookalike.expect(MessageType.ERROR, "server", "nickname gyumin is already in use");
            filler.send(MessageType.JOIN, "");
            filler.expect(MessageType.ERROR, "server", "nickname gyumin is already in use");
            // U+E0100 picks another shape for the letter before it, and shows nothing itself.
            selector.send(MessageType.JOIN, "");
            selector.expect(MessageType.ERROR, "server", "nickname gyumin is already in use");
            wideSpace.send(MessageType.JOIN, "");
            wideSpace.skipSystemUntil(MessageType.SYSTEM, "kim_lee joined the chat");
            escape.send(MessageType.JOIN, "");
            escape.skipSystemUntil(MessageType.SYSTEM, "red[31m joined the chat");

            // The emoji takes two chars, and only half of it would be left after 24.
            emoji.send(MessageType.JOIN, "");
            emoji.skipSystemUntil(MessageType.SYSTEM, longName + " joined the chat");
            gyumin.say("/whisper " + longName + " hi");
            emoji.skipSystemUntil(MessageType.SYSTEM, "whisper from gyumin to " + longName + ": hi");
        }
    }

    private static void strangerWhoNeverJoinsIsDropped(int port) throws IOException {
        try (TestClient stranger = new TestClient(port, "stranger")) {
            stranger.expectDisconnect();
        }
    }

    private static void serverSurvivesRunningOutOfThreads() throws Exception {
        // Java throws this error when the operating system refuses to start another thread.
        AtomicBoolean refused = new AtomicBoolean();
        ChatServer server = new ChatServer(0, 30_000, task -> {
            if (refused.compareAndSet(false, true)) {
                throw new OutOfMemoryError("unable to create native thread");
            }
            return new Thread(task);
        });
        withServer(server, port -> {
            try (TestClient unlucky = new TestClient(port, "unlucky");
                 TestClient gyumin = TestClient.join(port, "gyumin")) {
                unlucky.expectDisconnect();
                gyumin.say("hello");
                gyumin.expect(MessageType.CHAT, "gyumin", "hello");
            }
        });
    }

    private static void personWhoStopsReadingDoesNotBlockTheOthers(int port) throws IOException {
        try (TestClient gyumin = TestClient.join(port, "gyumin");
             TestClient guest = TestClient.join(port, "guest");
             TestClient stuck = new TestClient(port, "stuck")) {
            // Like a terminal paused with Ctrl+S: the screen stands still, but heartbeats keep coming.
            stuck.socket.setReceiveBufferSize(8 * 1024);
            stuck.send(MessageType.JOIN, "");
            stuck.keepSendingHeartbeats();

            // Without this every long message waits 40ms for the previous one to be confirmed.
            gyumin.socket.setTcpNoDelay(true);
            // About 19MB, far more than the operating system keeps for someone who does not read.
            String longText = "a".repeat(48_000);
            for (int i = 0; i < 300; i++) {
                gyumin.say(longText);
                gyumin.skipSystemUntil(MessageType.CHAT, longText);
                guest.skipSystemUntil(MessageType.CHAT, longText);
            }
            gyumin.say("/users");
            gyumin.skipSystemUntil(MessageType.SYSTEM, "connected users: guest, gyumin");
        }
    }

    private static void connectCrowd(int port, List<Socket> crowd) throws IOException {
        for (int i = 0; i < 100; i++) {
            crowd.add(new Socket(InetAddress.getLoopbackAddress(), port));
        }
    }

    private static void closeAll(List<Socket> sockets) throws IOException {
        for (Socket socket : sockets) {
            socket.close();
        }
    }

    private static String waitForLine(BufferedReader log, String text) throws IOException {
        String line;
        while ((line = log.readLine()) != null) {
            if (line.contains(text)) {
                return line;
            }
        }
        throw new AssertionError("the server stopped before logging <" + text + ">");
    }

    // Nobody types anything, so the program has to stop by itself.
    private static String screenAfterStop(Process program) throws Exception {
        if (!program.waitFor(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)) {
            program.destroyForcibly();
            throw new AssertionError("the client is still waiting for input");
        }
        return new String(program.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
    }

    private static Process startClientProgram(int port, String nickname) throws IOException {
        return new ProcessBuilder(
                System.getProperty("java.home") + "/bin/java", "-cp", System.getProperty("java.class.path"),
                ChatClient.class.getName(), "127.0.0.1", String.valueOf(port), nickname).start();
    }

    // Each test gets its own server on a free port, so nobody from an earlier test is still connected.
    private static void withServer(ServerTest test) throws Exception {
        withServer(new ChatServer(0), test);
    }

    private static void withServer(ChatServer newServer, ServerTest test) throws Exception {
        try (ChatServer server = newServer) {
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
        void run(int port) throws Exception;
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

        // Far more often than the limit of the server, so a slow machine does not matter. Ends with the connection.
        void keepSendingHeartbeats() {
            new Thread(() -> {
                try {
                    while (true) {
                        say("");
                        Thread.sleep(20);
                    }
                } catch (IOException | InterruptedException expected) {
                    // The test is over.
                }
            }, "test-heartbeat").start();
        }

        synchronized void send(MessageType type, String body) throws IOException {
            MessageCodec.write(socket.getOutputStream(), new Message(type, nickname, body));
        }

        void expect(MessageType type, String sender, String body) throws IOException {
            Message message = MessageCodec.read(socket.getInputStream());
            String expected = new Message(type, sender, body).toString();
            if (message == null || !expected.equals(message.toString())) {
                throw new AssertionError(nickname + " expected <" + expected + "> but got <" + message + ">");
            }
        }

        // People come and go at times the test does not control, so ignore those announcements.
        void skipSystemUntil(MessageType type, String body) throws IOException {
            Message message;
            do {
                message = MessageCodec.read(socket.getInputStream());
            } while (message != null && message.type() == MessageType.SYSTEM && !message.body().equals(body));
            if (message == null || message.type() != type || !message.body().equals(body)) {
                throw new AssertionError(nickname + " did not get the expected " + type);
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

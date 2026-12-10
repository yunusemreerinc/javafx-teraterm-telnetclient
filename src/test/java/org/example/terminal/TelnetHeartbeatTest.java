package org.example.terminal;

import org.junit.jupiter.api.Test;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.IntPredicate;
import static org.junit.jupiter.api.Assertions.*;

class TelnetHeartbeatTest {
    private static final Duration INTERVAL = Duration.ofMillis(200);
    private static final Duration TIMEOUT = Duration.ofMillis(100);

    @Test void healthyPeerRepliesRemainAvailableToTheNormalReader() throws Exception {
        try (Peer peer = new Peer(probe -> true); TelnetConnection connection = new TelnetConnection(80, 24)) {
            InputStream input = connection.openTelnet("127.0.0.1", peer.port());
            AtomicInteger failures = new AtomicInteger();
            BlockingQueue<Boolean> results = new LinkedBlockingQueue<>();
            connection.startHeartbeat(INTERVAL, TIMEOUT, 2, results::offer, error -> failures.incrementAndGet());
            // Calling start again must not create another monitor.
            connection.startHeartbeat(error -> failures.incrementAndGet());
            for (int i = 1; i <= 3; i++) {
                assertEquals(i, peer.probes.poll(3, TimeUnit.SECONDS));
                byte[] reply = new byte[3];
                assertTimeoutPreemptively(Duration.ofSeconds(2), () -> new DataInputStream(input).readFully(reply));
                assertEquals("ok\n", new String(reply, StandardCharsets.UTF_8));
                assertEquals(Boolean.TRUE, results.poll(2, TimeUnit.SECONDS));
            }
            assertTrue(connection.isConnected()); assertEquals(0, failures.get());
        }
    }
    @Test void twoConsecutiveMissesNotifyOnceAndCloseTheConnection() throws Exception {
        try (Peer peer = new Peer(probe -> false); TelnetConnection connection = new TelnetConnection(80, 24)) {
            connection.openTelnet("127.0.0.1", peer.port());
            CountDownLatch failed = new CountDownLatch(1); AtomicInteger failures = new AtomicInteger();
            AtomicReference<IOException> cause = new AtomicReference<>();
            BlockingQueue<Boolean> results = new LinkedBlockingQueue<>();
            connection.startHeartbeat(INTERVAL, TIMEOUT, 2, results::offer, error -> { cause.set(error); failures.incrementAndGet(); failed.countDown(); });
            assertEquals(1, peer.probes.poll(3, TimeUnit.SECONDS));
            assertFalse(failed.await(50, TimeUnit.MILLISECONDS)); assertTrue(connection.isConnected());
            assertEquals(Boolean.FALSE, results.poll(2, TimeUnit.SECONDS));
            assertTrue(failed.await(3, TimeUnit.SECONDS));
            assertEquals(Boolean.FALSE, results.poll(2, TimeUnit.SECONDS));
            assertTrue(cause.get() instanceof SocketTimeoutException);
            assertTrue(cause.get().getMessage().contains("2 consecutive unanswered AYT"));
            assertTimeoutPreemptively(Duration.ofSeconds(2), () -> { while (connection.isConnected()) Thread.sleep(5); });
            assertTrue(peer.disconnected.await(2, TimeUnit.SECONDS)); assertEquals(1, failures.get());
        }
    }
    @Test void aReplyResetsConsecutiveMisses() throws Exception {
        try (Peer peer = new Peer(probe -> probe % 2 == 0); TelnetConnection connection = new TelnetConnection(80, 24)) {
            InputStream input = connection.openTelnet("127.0.0.1", peer.port());
            AtomicInteger failures = new AtomicInteger();
            BlockingQueue<Boolean> results = new LinkedBlockingQueue<>();
            connection.startHeartbeat(INTERVAL, TIMEOUT, 2, results::offer, error -> failures.incrementAndGet());
            for (int i = 1; i <= 4; i++) {
                assertEquals(i, peer.probes.poll(3, TimeUnit.SECONDS));
                assertEquals(Boolean.valueOf(i % 2 == 0), results.poll(2, TimeUnit.SECONDS));
            }
            byte[] replies = new byte[6];
            assertTimeoutPreemptively(Duration.ofSeconds(2), () -> new DataInputStream(input).readFully(replies));
            assertTrue(connection.isConnected()); assertEquals(0, failures.get());
        }
    }
    @Test void closingDuringAnOutstandingProbeCancelsWithoutFailure() throws Exception {
        try (Peer peer = new Peer(probe -> false); TelnetConnection connection = new TelnetConnection(80, 24)) {
            connection.openTelnet("127.0.0.1", peer.port());
            CountDownLatch failed = new CountDownLatch(1);
            BlockingQueue<Boolean> results = new LinkedBlockingQueue<>();
            connection.startHeartbeat(INTERVAL, Duration.ofSeconds(3), 2, results::offer, error -> failed.countDown());
            assertEquals(1, peer.probes.poll(3, TimeUnit.SECONDS));
            assertTimeoutPreemptively(Duration.ofSeconds(1), connection::close);
            assertFalse(connection.isConnected()); assertTrue(peer.disconnected.await(2, TimeUnit.SECONDS));
            assertFalse(failed.await(400, TimeUnit.MILLISECONDS));
            assertTrue(results.isEmpty(), "Cancelled probes must not report a heartbeat result");
            assertNull(peer.probes.poll(50, TimeUnit.MILLISECONDS));
        }
    }
    @Test void aClosedConnectionCannotRestartItsHeartbeat() throws Exception {
        try (Peer peer = new Peer(probe -> true); TelnetConnection connection = new TelnetConnection(80, 24)) {
            connection.openTelnet("127.0.0.1", peer.port()); connection.close();
            AtomicInteger failures = new AtomicInteger();
            connection.startHeartbeat(INTERVAL, TIMEOUT, 2, error -> failures.incrementAndGet());
            assertTrue(peer.disconnected.await(2, TimeUnit.SECONDS));
            assertNull(peer.probes.poll(350, TimeUnit.MILLISECONDS)); assertEquals(0, failures.get());
        }
    }
    private static final class Peer implements AutoCloseable {
        final ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        final BlockingQueue<Integer> probes = new LinkedBlockingQueue<>();
        final CountDownLatch disconnected = new CountDownLatch(1);
        private volatile Socket socket;
        private volatile boolean closed;
        private final FutureTask<Void> task;

        Peer(IntPredicate respond) throws IOException {
            task = new FutureTask<>(() -> {
                try (Socket accepted = server.accept()) {
                    socket = accepted; accepted.setSoTimeout(5000);
                    InputStream input = accepted.getInputStream(); OutputStream output = accepted.getOutputStream();
                    int count = 0, value;
                    while ((value = input.read()) != -1) {
                        if (value != 255) continue;
                        int command = input.read();
                        if (command == 246) {
                            probes.offer(++count);
                            if (respond.test(count)) { output.write("ok\n".getBytes(StandardCharsets.UTF_8)); output.flush(); }
                        } else if (command >= 251 && command <= 254) input.read();
                        else if (command == 250) {
                            int previous = 0, next;
                            while ((next = input.read()) != -1) { if (previous == 255 && next == 240) break; previous = next; }
                        }
                    }
                } catch (SocketException ex) { if (!closed) throw ex; }
                finally { disconnected.countDown(); }
                return null;
            });
            Thread worker = new Thread(task, "test-telnet-ayt-peer"); worker.setDaemon(true); worker.start();
        }
        int port() { return server.getLocalPort(); }
        @Override public void close() throws Exception {
            closed = true;
            try { if (socket != null) socket.close(); server.close(); }
            finally { task.get(2, TimeUnit.SECONDS); }
        }
    }
}

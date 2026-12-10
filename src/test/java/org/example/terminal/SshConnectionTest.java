package org.example.terminal;

import com.jcraft.jsch.JSchException;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.Environment;
import org.apache.sshd.server.ExitCallback;
import org.apache.sshd.server.channel.ChannelSession;
import org.apache.sshd.server.command.Command;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class SshConnectionTest {
    @Test void passwordShellExchangesDataAndRemembersTrustedHost() throws Exception {
        try (Server fixture = new Server()) {
            AtomicInteger prompts = new AtomicInteger();
            for (int attempt = 0; attempt < 2; attempt++) {
                try (SshConnection connection = fixture.connection()) {
                    assertFalse(connection.isConnected());
                    InputStream input = connection.openSsh("127.0.0.1", fixture.port(), "user", "password", "", (host, fingerprint) -> {
                        assertTrue(fingerprint.startsWith("SHA256:")); prompts.incrementAndGet(); return true;
                    });
                    TerminalConnection common = connection;
                    assertTrue(common.isConnected()); assertEquals("ready\n", read(input, 6));
                    common.send("ping"); assertEquals("ping", read(input, 4));
                    common.resize(100, 40); common.close(); assertFalse(common.isConnected());
                }
            }
            assertEquals(1, prompts.get());
            assertTrue(Files.size(fixture.knownHosts) > 0);
        }
    }
    @Test void rejectedUnknownKeyIsNotSavedAndRemainsDisconnected() throws Exception {
        try (Server fixture = new Server(); SshConnection connection = fixture.connection()) {
            assertThrows(JSchException.class, () -> connection.openSsh("127.0.0.1", fixture.port(), "user", "password", "", (host, fingerprint) -> false));
            assertFalse(connection.isConnected()); assertEquals(0, Files.size(fixture.knownHosts));
        }
    }
    @Test void changedHostKeyIsRejectedWithoutOfferingReplacement() throws Exception {
        try (Server fixture = new Server()) {
            try (SshConnection connection = fixture.connection()) {
                connection.openSsh("127.0.0.1", fixture.port(), "user", "password", "", (host, fingerprint) -> true);
            }
            fixture.replaceHostKey();
            AtomicInteger prompts = new AtomicInteger();
            try (SshConnection connection = fixture.connection()) {
                assertThrows(JSchException.class, () -> connection.openSsh("127.0.0.1", fixture.port(), "user", "password", "", (host, fingerprint) -> { prompts.incrementAndGet(); return true; }));
                assertFalse(connection.isConnected()); assertEquals(0, prompts.get());
            }
        }
    }
    @Test void wrongPasswordDoesNotReportConnected() throws Exception {
        try (Server fixture = new Server(); SshConnection connection = fixture.connection()) {
            assertThrows(JSchException.class, () -> connection.openSsh("127.0.0.1", fixture.port(), "user", "wrong", "", (host, fingerprint) -> true));
            assertFalse(connection.isConnected());
        }
    }
    @Test void cancelledConnectionCannotOpenOrWrite() throws Exception {
        try (Server fixture = new Server(); SshConnection connection = fixture.connection()) {
            connection.close(); assertFalse(connection.isConnected());
            assertThrows(IOException.class, () -> connection.send("test"));
            assertThrows(IOException.class, () -> connection.openSsh("127.0.0.1", fixture.port(), "user", "password", "", (host, fingerprint) -> true));
            connection.close(); assertFalse(connection.isConnected());
        }
    }
    @Test void cancellingDuringHostVerificationStopsOpeningAndDoesNotSaveKey() throws Exception {
        try (Server fixture = new Server(); SshConnection connection = fixture.connection()) {
            assertThrows(Exception.class, () -> connection.openSsh("127.0.0.1", fixture.port(), "user", "password", "", (host, fingerprint) -> { connection.close(); return true; }));
            assertFalse(connection.isConnected()); assertEquals(0, Files.size(fixture.knownHosts));
        }
    }
    @Test void authenticatedSessionWithoutShellIsNotConnected() throws Exception {
        try (Server fixture = new Server(); SshConnection connection = fixture.connection()) {
            fixture.server.setShellFactory(channel -> { throw new IOException("Shell unavailable"); });
            assertThrows(JSchException.class, () -> connection.openSsh("127.0.0.1", fixture.port(), "user", "password", "", (host, fingerprint) -> true));
            assertFalse(connection.isConnected());
        }
    }
    @Test void privateKeyAuthenticationStillOpensShell() throws Exception {
        Path privateKey = Files.createTempFile("terminal-ssh-private-key-", ".pem");
        try (Server fixture = new Server(); SshConnection connection = fixture.connection()) {
            KeyPair key = rsaKey();
            fixture.server.setPublickeyAuthenticator((user, publicKey, session) -> user.equals("user") && Arrays.equals(key.getPublic().getEncoded(), publicKey.getEncoded()));
            String pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(key.getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n";
            Files.write(privateKey, pem.getBytes(StandardCharsets.US_ASCII));
            InputStream input = connection.openSsh("127.0.0.1", fixture.port(), "user", "", privateKey.toString(), (host, fingerprint) -> true);
            assertTrue(connection.isConnected()); assertEquals("ready\n", read(input, 6));
        } finally { Files.deleteIfExists(privateKey); }
    }
    private static String read(InputStream input, int count) {
        byte[] bytes = new byte[count];
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> new DataInputStream(input).readFully(bytes));
        return new String(bytes, StandardCharsets.UTF_8);
    }
    private static KeyPair rsaKey() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048); return generator.generateKeyPair();
    }
    private static final class Server implements AutoCloseable {
        final Path knownHosts = Files.createTempFile("terminal-ssh-known-hosts-", ".txt");
        SshServer server;
        Server() throws Exception {
            server = startServer(0);
        }
        int port() { return server.getPort(); }
        SshConnection connection() { return new SshConnection(80, 24, knownHosts); }
        void replaceHostKey() throws Exception {
            int port = port(); server.stop(true); server = startServer(port);
        }
        private SshServer startServer(int port) throws Exception {
            SshServer result = SshServer.setUpDefaultServer();
            result.setHost("127.0.0.1"); result.setPort(port);
            KeyPair key = rsaKey(); result.setKeyPairProvider(session -> Collections.singletonList(key));
            result.setPasswordAuthenticator((user, password, session) -> user.equals("user") && password.equals("password"));
            result.setShellFactory(channel -> new EchoShell()); result.start(); return result;
        }
        @Override public void close() throws Exception {
            try { server.stop(true); } finally { Files.deleteIfExists(knownHosts); }
        }
    }
    private static final class EchoShell implements Command {
        private InputStream input;
        private OutputStream output;
        private ExitCallback exit;
        private Thread worker;
        public void setInputStream(InputStream input) { this.input = input; }
        public void setOutputStream(OutputStream output) { this.output = output; }
        public void setErrorStream(OutputStream error) { }
        public void setExitCallback(ExitCallback exit) { this.exit = exit; }
        public void start(ChannelSession channel, Environment environment) {
            worker = new Thread(() -> {
                try {
                    output.write("ready\n".getBytes(StandardCharsets.UTF_8)); output.flush();
                    byte[] bytes = new byte[1024]; int count;
                    while ((count = input.read(bytes)) != -1) { output.write(bytes, 0, count); output.flush(); }
                } catch (IOException ignored) { }
                finally { exit.onExit(0); }
            }, "test-ssh-shell");
            worker.setDaemon(true); worker.start();
        }
        public void destroy(ChannelSession channel) { if (worker != null) worker.interrupt(); }
    }
}

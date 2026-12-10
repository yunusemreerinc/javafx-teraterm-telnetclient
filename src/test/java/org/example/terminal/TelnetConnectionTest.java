package org.example.terminal;

import org.junit.jupiter.api.Test;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class TelnetConnectionTest {
    @Test void telnetNegotiatesAndExchangesData() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                Future<String> peer = executor.submit(() -> {
                    try (Socket socket = server.accept()) {
                        socket.setSoTimeout(5000);
                        InputStream in = socket.getInputStream(); OutputStream out = socket.getOutputStream();
                        // Ask for terminal type, then ignore the client's IAC negotiation triples.
                        out.write(new byte[]{(byte)255, (byte)253, 24});
                        out.write("login: ".getBytes(StandardCharsets.UTF_8)); out.flush();
                        StringBuilder received = new StringBuilder();
                        while (received.length() < 4) {
                            int b = in.read(); if (b < 0) break;
                            if (b == 255) { int command = in.read(); if (command >= 251 && command <= 254) in.read(); else if (command == 250) { int previous = 0, next; while ((next = in.read()) >= 0) { if (previous == 255 && next == 240) break; previous = next; } } }
                            else received.append((char)b);
                        }
                        return received.toString();
                    }
                });
                try (TelnetConnection connection = new TelnetConnection(80, 24)) {
                    assertFalse(connection.isConnected());
                    InputStream input = connection.openTelnet("127.0.0.1", server.getLocalPort());
                    assertTrue(connection.isConnected());
                    byte[] prompt = new byte[7];
                    new DataInputStream(input).readFully(prompt);
                    assertEquals("login: ", new String(prompt, StandardCharsets.UTF_8));
                    connection.send("user");
                    assertEquals("user", peer.get(6, TimeUnit.SECONDS));
                    connection.close();
                    assertFalse(connection.isConnected());
                }
            } finally { executor.shutdownNow(); }
        }
    }
    @Test void cancelledConnectionCannotOpenOrWrite() {
        TelnetConnection connection = new TelnetConnection(80, 24);
        assertFalse(connection.isConnected());
        connection.close(); assertFalse(connection.isConnected());
        assertThrows(IOException.class, () -> connection.send("test"));
        assertThrows(IOException.class, () -> connection.openTelnet("127.0.0.1", 23));
        connection.close();
        assertFalse(connection.isConnected());
    }
    @Test void failedConnectionIsNotConnected() throws Exception {
        int unusedPort;
        try (ServerSocket reservation = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            unusedPort = reservation.getLocalPort();
        }
        try (TelnetConnection connection = new TelnetConnection(80, 24)) {
            assertThrows(IOException.class, () -> connection.openTelnet("127.0.0.1", unusedPort));
            assertFalse(connection.isConnected());
        }
    }
}

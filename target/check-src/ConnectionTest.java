package org.example.terminal;

import org.junit.jupiter.api.Test;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class ConnectionTest {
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
                try (Connection connection = new Connection(80, 24)) {
                    InputStream input = connection.openTelnet("127.0.0.1", server.getLocalPort());
                    assertEquals("login: ", new String(input.readNBytes(7), StandardCharsets.UTF_8));
                    connection.send("user");
                    assertEquals("user", peer.get(6, TimeUnit.SECONDS));
                }
            } finally { executor.shutdownNow(); }
        }
    }
    @Test void cancelledConnectionCannotOpenOrWrite() {
        Connection connection = new Connection(80, 24); connection.close();
        assertThrows(IOException.class, () -> connection.send("test"));
        assertThrows(IOException.class, () -> connection.openTelnet("127.0.0.1", 23));
        connection.close();
    }
}

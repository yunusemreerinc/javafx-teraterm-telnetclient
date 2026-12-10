package org.example.terminal;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import org.apache.commons.net.telnet.TelnetClient;
import org.apache.commons.net.SocketClient;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class TcpKeepAliveTest {
    interface ReadOptions extends StdCallLibrary {
        int getsockopt(Pointer socket, int level, int option, IntByReference value, IntByReference length);
        int WSAGetLastError();
    }
    private void windowsJava8() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows")
                && "1.8".equals(System.getProperty("java.specification.version")));
    }
    @Test void windowsAppliesIdleAndRetrySettingsOnlyToTheRequestedSocket() throws Exception {
        windowsJava8();
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
             Socket peer = server.accept()) {
            assertFalse(client.getKeepAlive()); assertFalse(peer.getKeepAlive());
            TcpKeepAlive.configure(client);
            assertTrue(client.getKeepAlive());
            ReadOptions api = Native.load("Ws2_32", ReadOptions.class);
            assertEquals(15, option(api, client, 3)); // Windows TCP_KEEPIDLE, seconds.
            assertEquals(3, option(api, client, 17)); // Windows TCP_KEEPINTVL, seconds.
            assertEquals(3, option(api, client, 16)); // Windows TCP_KEEPCNT.
            TcpKeepAlive.configure(client, 37, 5, 2);
            assertEquals(37, option(api, client, 3));
            assertEquals(5, option(api, client, 17));
            assertEquals(2, option(api, client, 16));
            TcpKeepAlive.configure(client, TcpKeepAlive.MAX_SECONDS, 1);
            assertEquals(TcpKeepAlive.MAX_SECONDS, option(api, client, 3));
            assertEquals(1, option(api, client, 17));
            assertEquals(3, option(api, client, 16));
            for (int count : new int[]{1, 255}) {
                TcpKeepAlive.configure(client, 10, 3, count);
                assertEquals(count, option(api, client, 16));
                assertEquals(10, option(api, client, 3));
                assertEquals(3, option(api, client, 17));
            }
            assertFalse(peer.getKeepAlive(), "The peer socket must retain its own options");
            client.getOutputStream().write(42); client.getOutputStream().flush();
            peer.setSoTimeout(2000); assertEquals(42, peer.getInputStream().read());
        }
    }
    @Test void closedAndUnconnectedSocketsCannotBeConfigured() throws Exception {
        windowsJava8();
        try (Socket socket = new Socket()) {
            assertThrows(IOException.class, () -> TcpKeepAlive.configure(socket));
            socket.close();
            assertThrows(IOException.class, () -> TcpKeepAlive.configure(socket));
        }
    }
    @Test void invalidTimingsAreRejectedBeforeEnablingTheSocket() throws Exception {
        windowsJava8();
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
             Socket peer = server.accept()) {
            for (int invalid : new int[]{0, -1, TcpKeepAlive.MAX_SECONDS + 1, Integer.MAX_VALUE}) {
                assertThrows(IllegalArgumentException.class, () -> TcpKeepAlive.configure(client, invalid, 3));
                assertThrows(IllegalArgumentException.class, () -> TcpKeepAlive.configure(client, 15, invalid));
            }
            for (int invalid : new int[]{0, -1, 256, Integer.MAX_VALUE}) {
                assertThrows(IllegalArgumentException.class, () -> TcpKeepAlive.configure(client, 15, 3, invalid));
            }
            assertFalse(client.getKeepAlive()); assertFalse(peer.getKeepAlive());
        }
    }
    @Test void telnetKeepsTcpKeepaliveOffUntilExplicitlyEnabled() throws Exception {
        windowsJava8();
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             TelnetConnection connection = new TelnetConnection(80, 24)) {
            connection.openTelnet("127.0.0.1", server.getLocalPort());
            try (Socket peer = server.accept()) {
                Field field = TelnetConnection.class.getDeclaredField("telnet"); field.setAccessible(true);
                TelnetClient client = (TelnetClient) field.get(connection);
                assertFalse(client.getKeepAlive());
                connection.enableTcpKeepAlive();
                assertTrue(client.getKeepAlive()); assertTrue(connection.isConnected());
                connection.enableTcpKeepAlive(10, 3, 2);
                Field transport = SocketClient.class.getDeclaredField("_socket_"); transport.setAccessible(true);
                Socket socket = (Socket) transport.get(client);
                ReadOptions api = Native.load("Ws2_32", ReadOptions.class);
                assertEquals(10, option(api, socket, 3));
                assertEquals(3, option(api, socket, 17));
                assertEquals(2, option(api, socket, 16));
                connection.close(); assertFalse(connection.isConnected());
                assertThrows(IOException.class, connection::enableTcpKeepAlive);
            }
        }
    }
    @Test void tcpKeepaliveCannotStartBeforeTelnetOpening() {
        try (TelnetConnection connection = new TelnetConnection(80, 24)) {
            assertThrows(IOException.class, connection::enableTcpKeepAlive);
            assertFalse(connection.isConnected());
        }
    }
    private int option(ReadOptions api, Socket socket, int option) throws IOException {
        IntByReference value = new IntByReference(), length = new IntByReference(4);
        int result = api.getsockopt(TcpKeepAlive.socketHandle(socket), 6, option, value, length);
        assertEquals(0, result, "getsockopt failed: " + api.WSAGetLastError());
        assertEquals(4, length.getValue());
        return value.getValue();
    }
}

package org.example.terminal;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import java.io.FileDescriptor;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.Socket;
import java.net.SocketImpl;

/** Per-socket Windows settings for the Java 8 runtime; never changes registry defaults. */
final class TcpKeepAlive {
    static final int DEFAULT_IDLE_SECONDS = 15;
    static final int DEFAULT_RETRY_SECONDS = 3;
    static final int DEFAULT_PROBE_COUNT = 3;
    static final int MAX_PROBE_COUNT = 255;
    static final int MAX_SECONDS = (int) (0xffff_ffffL / 1000);
    private static final int SIO_KEEPALIVE_VALS = 0x98000004;
    private static final int IPPROTO_TCP = 6;
    private static final int TCP_KEEPCNT = 16;

    interface Winsock extends StdCallLibrary {
        int WSAIoctl(Pointer socket, int command, Pointer input, int inputSize,
                     Pointer output, int outputSize, IntByReference bytesReturned,
                     Pointer overlapped, Pointer completionRoutine);
        int setsockopt(Pointer socket, int level, int option, IntByReference value, int length);
        int getsockopt(Pointer socket, int level, int option, IntByReference value, IntByReference length);
        int WSAGetLastError();
    }
    private static final class Api {
        static final Winsock INSTANCE = Native.load("Ws2_32", Winsock.class);
    }
    private TcpKeepAlive() { }

    static void configure(Socket socket) throws IOException {
        configure(socket, DEFAULT_IDLE_SECONDS, DEFAULT_RETRY_SECONDS);
    }

    static void configure(Socket socket, int idleSeconds, int retrySeconds) throws IOException {
        configure(socket, idleSeconds, retrySeconds, DEFAULT_PROBE_COUNT);
    }

    static void configure(Socket socket, int idleSeconds, int retrySeconds, int probeCount) throws IOException {
        if (idleSeconds < 1 || idleSeconds > MAX_SECONDS || retrySeconds < 1 || retrySeconds > MAX_SECONDS) {
            throw new IllegalArgumentException("TCP keepalive idle and retry must be whole seconds from 1 to " + MAX_SECONDS + ".");
        }
        if (probeCount < 1 || probeCount > MAX_PROBE_COUNT) {
            throw new IllegalArgumentException("TCP keepalive probe count must be a whole number from 1 to " + MAX_PROBE_COUNT + ".");
        }
        if (!System.getProperty("os.name", "").startsWith("Windows")) {
            throw new IOException("TCP keepalive timing configuration requires Windows.");
        }
        if (!"1.8".equals(System.getProperty("java.specification.version"))) {
            throw new IOException("TCP keepalive timing configuration requires the bundled Java 8 runtime.");
        }
        if (socket == null || socket.isClosed() || !socket.isConnected()) {
            throw new IOException("TCP keepalive requires an open connection.");
        }
        try {
            Pointer handle = socketHandle(socket);
            // Windows tcp_keepalive contains three DWORDs, including on 64-bit Windows.
            Memory settings = new Memory(12);
            settings.setInt(0, 1);
            settings.setInt(4, (int) (idleSeconds * 1000L));
            settings.setInt(8, (int) (retrySeconds * 1000L));
            Winsock api = Api.INSTANCE;
            int result = api.WSAIoctl(handle, SIO_KEEPALIVE_VALS, settings, 12,
                    null, 0, new IntByReference(), null, null);
            if (result != 0) {
                throw new IOException("Cannot configure TCP keepalive (Windows error " + api.WSAGetLastError() + ").");
            }
            // Set the count after SIO_KEEPALIVE_VALS, which may reset the probe count.
            if (api.setsockopt(handle, IPPROTO_TCP, TCP_KEEPCNT, new IntByReference(probeCount), 4) != 0) {
                throw probeCountFailure("set", api.WSAGetLastError());
            }
            IntByReference actualCount = new IntByReference(), length = new IntByReference(4);
            if (api.getsockopt(handle, IPPROTO_TCP, TCP_KEEPCNT, actualCount, length) != 0) {
                throw probeCountFailure("verify", api.WSAGetLastError());
            }
            if (length.getValue() != 4 || actualCount.getValue() != probeCount) {
                throw new IOException("Windows did not apply the requested TCP keepalive probe count (requested "
                        + probeCount + ", reported " + actualCount.getValue() + ").");
            }
            if (!socket.getKeepAlive()) throw new IOException("Windows did not enable TCP keepalive.");
        } catch (LinkageError | RuntimeException ex) {
            throw new IOException("Cannot configure TCP keepalive: " + ex.getMessage(), ex);
        }
    }

    private static IOException probeCountFailure(String operation, int error) {
        String message = "Cannot " + operation + " TCP keepalive probe count (Windows error " + error + ").";
        if (error == 10042 || error == 10045) {
            message += " This requires Windows 10 version 1703 or later, or Windows 11, with TCP_KEEPCNT support.";
        }
        return new IOException(message);
    }

    // Java 8 has no public native-socket accessor. Its Windows SocketImpl uses FileDescriptor.fd.
    static Pointer socketHandle(Socket socket) throws IOException {
        try {
            Field implementation = Socket.class.getDeclaredField("impl");
            implementation.setAccessible(true);
            Object impl = implementation.get(socket);
            Field descriptor = SocketImpl.class.getDeclaredField("fd");
            descriptor.setAccessible(true);
            FileDescriptor fd = (FileDescriptor) descriptor.get(impl);
            if (fd == null || !fd.valid()) throw new IOException("The TCP socket descriptor is closed.");
            Field value = FileDescriptor.class.getDeclaredField("fd");
            value.setAccessible(true);
            int number = value.getInt(fd);
            if (number == -1) throw new IOException("Unsupported Java 8 TCP socket descriptor.");
            return Pointer.createConstant(Integer.toUnsignedLong(number));
        } catch (ReflectiveOperationException | RuntimeException ex) {
            throw new IOException("Cannot access this runtime's TCP socket for keepalive configuration.", ex);
        }
    }
}

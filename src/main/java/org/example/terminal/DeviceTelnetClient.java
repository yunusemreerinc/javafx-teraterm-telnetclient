package org.example.terminal;

import org.apache.commons.net.telnet.EchoOptionHandler;
import org.apache.commons.net.telnet.SuppressGAOptionHandler;
import org.apache.commons.net.telnet.TelnetClient;
import org.apache.commons.net.telnet.TerminalTypeOptionHandler;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

public class DeviceTelnetClient {

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 2) {
            System.out.println(
                    "Usage: DeviceTelnetClient <device-ip> [port]");
            return;
        }

        String deviceIp = args[0];
        int port = args.length == 2
                ? Integer.parseInt(args[1]) : 23;

        TelnetClient client = new TelnetClient();

        AtomicBoolean closing = new AtomicBoolean(false);
        AtomicBoolean readerStopped = new AtomicBoolean(false);

        Thread readerThread = null;

        client.addOptionHandler(
                new TerminalTypeOptionHandler(
                        "VT100", false, false, true, false));

        client.addOptionHandler(
                new EchoOptionHandler(
                        false, false, false, true));

        client.addOptionHandler(
                new SuppressGAOptionHandler(
                        false, false, true, true));

        client.setConnectTimeout(5000);

        try {
            System.out.printf(
                    "Connecting to %s:%d...%n", deviceIp, port);

            client.connect(deviceIp, port);

            InputStream input = client.getInputStream();
            OutputStream output = client.getOutputStream();

            System.out.println("TCP connection established.");
            System.out.println(
                    "Wait for the device's banner or login prompt.");
            System.out.println(
                    "Enter login details if requested, then your commands.");
            System.out.println(
                    "Type /quit to close this client.");

            // Only this application thread reads device data.
            readerThread = new Thread(() -> {
                byte[] buffer = new byte[4096];

                try {
                    int count;

                    while ((count = input.read(buffer)) != -1) {
                        // Display data immediately,
                        // even without a newline.
                        System.out.write(buffer, 0, count);
                        System.out.flush();
                    }

                    if (!closing.get()) {
                        System.err.println(
                                "\nDevice closed the connection. " +
                                        "Press Enter to exit.");
                    }

                } catch (IOException e) {
                    if (!closing.get()) {
                        System.err.println(
                                "\nReceive failed: " + e.getMessage());
                        System.err.println("Press Enter to exit.");
                    }
                } finally {
                    readerStopped.set(true);
                }

            }, "device-telnet-reader");

            readerThread.setDaemon(true);
            readerThread.start();

            BufferedReader keyboard = new BufferedReader(
                    new InputStreamReader(
                            System.in, StandardCharsets.UTF_8));

            String command;

            while ((command = keyboard.readLine()) != null) {
                if (readerStopped.get()
                        || "/quit".equals(command)) {
                    break;
                }

                output.write(
                        (command + "\r\n")
                                .getBytes(StandardCharsets.US_ASCII));

                output.flush();
            }

        } finally {
            closing.set(true);

            try {
                if (client.isConnected()) {
                    client.disconnect();
                }
            } finally {
                if (readerThread != null) {
                    readerThread.join(2000);
                }
            }

            System.out.println("\nClient closed.");
        }
    }
}

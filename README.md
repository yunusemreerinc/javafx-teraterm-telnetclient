# JavaFX Terminal

A desktop SSH and Telnet client with an interactive native JavaFX terminal.

## Run

Install a **JDK 8 that includes JavaFX 8** (such as Oracle JDK 8 or a JavaFX-enabled JDK 8 distribution) and **Maven 3.8+**. Set `JAVA_HOME` to that JDK, then run from this folder:

```powershell
mvn clean test
mvn compile exec:java
```

In IntelliJ IDEA, open `pom.xml` as a Maven project, select the JavaFX-enabled JDK 8 as the project SDK and Maven runner JDK, reload Maven, then run `TerminalApp.main()` or the `compile exec:java` Maven goals. JavaFX comes from the JDK; the project does not use OpenJFX 17 modules. A plain OpenJDK 8 installation without JavaFX will not compile the UI.

The lower **Received device output** text area is read-only and shows incoming device text. Each received line begins with a local computer timestamp, including seconds, such as `[2026-12-02 20:04:05]`. The timestamp is captured when the start of the line is read, so fragmented network reads do not add duplicate timestamps. CR, LF, and CRLF separate lines; partial lines appear immediately. Outgoing keystrokes and application status messages are not added to it; commands echoed back by the device are incoming text and will appear. Drag the divider to resize the two displays. The area retains the latest 1,000,000 characters and clears when a new connection starts, or when you click **Clear received output**. ANSI formatting is interpreted in the main terminal; the lower area is a plain text transcript. The main terminal and file log keep their original incoming text without these timestamps.

The main terminal retains up to **10,000 scrollback lines**, including their colors and bold formatting. Use the mouse wheel or the scrollbar on its right to browse history. **Shift+Page Up / Shift+Page Down** scroll by a page; **Ctrl+Home** goes to the oldest retained line and **Ctrl+End** returns to live output. New output keeps your place while you are browsing; typing or pasting returns to the live screen. **Clear screen** and starting a new connection clear terminal history. Alternate-screen applications do not add their redraws to normal scrollback. Resizing does not reflow old lines; narrower windows clip them until widened again.

Select text in the main terminal by **clicking and dragging**. **Double-click** selects a word and **triple-click** selects a whole line; dragging after either extends by words or lines. **Alt+drag** selects a rectangular block. Keep dragging above or below the text area to scroll automatically and extend the selection through history. Selected text stays highlighted as normal output arrives, until cleared or its earliest selected line expires from scrollback. Screen erases, terminal resets, or screen-mode switches clear selections that no longer refer to the same content. A single click without dragging clears a selection.

**Copy**, **Ctrl+Shift+C**, and right-click **Copy** copy the selected text, or the visible terminal page when there is no selection. Right-click **Select All** or **Ctrl+Shift+A** selects the retained history and current screen together. Rectangular copies preserve spaces within the selected columns; line copies omit blank padding at the right. **Ctrl+C** continues to interrupt the remote command.

## Windows executable

Extract `dist/JavaFXTerminal-windows.zip` and double-click `JavaFXTerminal.exe` inside the extracted folder. Keep the `app` and `runtime` folders alongside the executable. This portable bundle includes Java 8 and JavaFX, so the destination computer does not need Java or Maven installed. The launcher uses the Windows .NET Framework 4 runtime.

To rebuild the bundle on Windows after downloading Maven dependencies:

```powershell
.\packaging\build-windows.ps1
```

The script uses `JAVA_HOME` when set. Otherwise it looks for a JavaFX-enabled JDK 8 through `javac` on PATH and common installation folders under Program Files. You can also specify the JDK explicitly:

```powershell
.\packaging\build-windows.ps1 -JavaHome 'C:\Program Files\Java\jdk1.8.0_321'
```

The script works from any current directory. It compiles the Java sources and a Windows launcher, bundles the selected JDK's JavaFX-enabled JRE, and creates the ZIP. Rebuilding replaces the generated bundle and ZIP in `dist` after the new package is complete. The previous package is retained under `target/windows-package-<id>/previous`; a failed compilation or ZIP creation leaves the current package in place. Close the application before rebuilding so Windows can move its files.

If PowerShell blocks script execution, run `powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\packaging\build-windows.ps1` from the project folder. This changes the policy only for that PowerShell process.

The executable is unsigned. The bundled runtime's architecture determines which Windows computers it supports. Runtime license notices are retained; check the selected runtime's redistribution terms before distributing the bundle publicly.

## Connect

1. Choose SSH (default port 22) or Telnet (default port 23).
2. Enter a hostname/IP and port.
3. For SSH, enter a username and password, or select a private key and enter its passphrase in the password field. Key authentication uses the key instead of the password.
4. Click Connect and type directly into the terminal. Telnet login prompts appear in the terminal.

Unknown SSH hosts display their SHA-256 fingerprint for approval. Accepted keys are remembered in `~/.javafx-terminal/known_hosts`. Changed host keys are rejected; verify any legitimate server key change before editing that file. Passwords are cleared from the form on connection and are never saved.

For Telnet, **AYT heartbeat** is selected by default. It sends an Are You There request over the existing connection every **15 seconds**, waits up to **3 seconds** for a response, and closes the connection with a heartbeat timeout error after **two consecutive unanswered requests**. A response resets the missed-request count. Probes run in the background and stop on disconnect. Clear the checkbox before connecting if your device does not support AYT; its setting applies to the next connection. Device replies may appear in the terminal and received output. SSH uses its own protocol keepalives.

The read-only **Heartbeat results** text area appends `heartbeat successful` for each successful AYT probe and `heartbeat failed` for each missed probe or probe I/O error, one result per line. The first missed probe is shown even though the connection remains open until the second consecutive miss. Manually cancelling a probe does not add a failure entry. Results clear when a new connection starts and retain the latest 100,000 characters. Drag the dividers to resize the terminal, received output, and monitor panels.

For a Telnet device without AYT support, clear **AYT heartbeat** and select **TCP keepalive** before connecting. Set **Idle (s)**, **Retry (s)**, and **Probes** beside the checkbox. The defaults are **15 seconds**, **3 seconds**, and **3 probes**. Idle and Retry accept whole seconds from **1 to 4294967**, the maximum whole-second value that fits Windows' unsigned 32-bit millisecond settings. Probes accepts a whole number from **1 to 255** and controls how many unanswered probes Windows sends before terminating the connection.

All three fields are editable immediately on startup and whenever disconnected, regardless of the selected protocol or checkbox state. They are locked while a connection is opening or active. The values are used when TCP keepalive is selected for Telnet, are retained for reconnecting while the app stays open, and reset to defaults when the app restarts. Invalid values show an error before connecting when TCP keepalive is enabled.

TCP keepalive is off by default and is independent of AYT. Configurable probe count requires **Windows 10 version 1703 or later, or Windows 11**, with the bundled Java 8 runtime. JNA calls `SIO_KEEPALIVE_VALS` for the idle/retry times, then `setsockopt(TCP_KEEPCNT)` for the probe count. The app reads the count back before reporting configuration success. If the count cannot be set or verified, the connection attempt fails with an error rather than silently retaining a different count. It changes only that socket; no registry changes, administrator access, or Windows restart are needed.

For an otherwise idle connection, a rough failure-time estimate is `idle + retry × probes`, measured from the last activity. For example, 10 seconds idle, 3 seconds retry, and 3 probes gives approximately 19 seconds. This is not a guaranteed deadline: Windows scheduling and normal TCP data/retransmission behavior can affect detection. TCP keepalive checks the TCP connection rather than the responsiveness of the device's application.

The separate, read-only **TCP keepalive status** text area reports the selected timings and verified count, for example `TCP keepalive configured successfully (idle 15 s, retry 3 s, probes 3).` **This is configuration success, not a successful probe.** Windows does not provide individual probe result callbacks through this API, so the app does not print periodic success messages. The area also shows configuration errors, connection failures, remote closure, and manual disconnection. Connection errors are reported with their actual message and are not automatically attributed to a keepalive timeout. If the requested native configuration is unavailable, the connection attempt fails with a clear error. These results clear for each new connection and retain the latest 100,000 characters. Both keepalive checkboxes are locked during a connection and apply to the next connection.

Arrow keys, Home/End, Insert/Delete, Page Up/Down, F1–F12 and Ctrl combinations are sent to the remote session, except the local scrollback and selection shortcuts listed above. The **Backspace** selector chooses Ctrl+H (`0x08`, the Telnet default) or DEL (`0x7F`, the SSH default). Change it if the connected device expects the other code; it applies immediately. The device controls line editing and echoes the resulting cursor movement or erased characters back to the terminal. Ctrl+C interrupts the remote command. Ctrl+Shift+C copies selected text or the visible page; Ctrl+Shift+V pastes. Paste sends clipboard text immediately, including newlines. Start log records received UTF-8 output, including escape sequences, to a selected file. Disconnect or close the window to end the session.

## Connection classes

Telnet and SSH use separate implementations of `TerminalConnection`:

| Class | Responsibility |
| --- | --- |
| `TerminalConnection` | Common interface for `send()`, `resize()`, `isConnected()`, and `close()`. |
| `TelnetConnection` | `openTelnet(host, port)`, Telnet option negotiation, optional `startHeartbeat(onResult, onFailure)` AYT monitoring, `enableTcpKeepAlive(idleSeconds, retrySeconds, probeCount)`, connection state, and cleanup. The two-argument overload uses 3 probes; the no-argument overload uses all defaults. |
| `TcpKeepAlive` | Internal Windows per-socket keepalive configuration through JNA. Java 8 socket descriptor access is isolated here; unsupported runtimes fail clearly when TCP keepalive is requested. |
| `SshConnection` | `openSsh(host, port, username, password, key, trust)`, authentication, host-key verification, keepalives, shell channel, and cleanup. |
| `AbstractTerminalConnection` | Internal shared code for outgoing UTF-8 data, cancellation, terminal dimensions, and the static `CONNECTION_TIMEOUT_MS` constant (10,000 ms). |

Both opening methods return the incoming `InputStream`. `TerminalApp` creates the selected implementation before opening it so it can cancel an in-progress connection, then uses the same background reading loop and display code for either protocol. `isConnected()` reports local transport state; the method itself does not probe the device or confirm a Telnet login. When enabled, the separate Telnet heartbeat closes an unresponsive connection, making `isConnected()` false. It uses Commons Net's existing Telnet reader rather than adding a competing input reader. Heartbeat result and failure callbacks run on the heartbeat thread; `TerminalApp` posts display updates to the JavaFX thread. The original `startHeartbeat(onFailure)` overload remains available. Use a new connection object for each connection attempt.

The SSH tests use an in-process Apache MINA SSHD server bound to loopback to check authentication, shell I/O, host-key persistence and rejection, and cancellation. This server library is a test dependency and is not included in the executable bundle.

## Scope

The screen handles common ANSI/VT100 cursor movement, erasing, scrolling regions, alternate screen, basic bold and 16/256 colors. It advertises `vt100`; SSH and Telnet negotiate terminal dimensions. Text is UTF-8. Network reads, writes and connection setup run in background threads, with bounded queues for terminal traffic.

This is a starting application, not full Tera Term feature parity. It has no serial connections, macros, file transfers, tabs, mouse reporting, full Unicode cell-width handling or complete VT/xterm emulation. Some full-screen programs may need additional terminal sequences. Telnet transmits traffic without encryption; use SSH for encrypted connections. SSH currently supports password or private-key authentication, not keyboard-interactive/MFA.

Libraries: [OpenJFX](https://openjfx.io/), [Apache Commons Net](https://commons.apache.org/proper/commons-net/), the maintained [JSch fork](https://github.com/mwiede/jsch), and [JNA](https://github.com/java-native-access/jna). The Windows bundle includes JNA and its native loader. TCP keepalive configuration follows Microsoft's [SIO_KEEPALIVE_VALS documentation](https://learn.microsoft.com/en-us/windows/win32/winsock/sio-keepalive-vals) and [TCP_KEEPCNT socket option documentation](https://learn.microsoft.com/en-us/windows/win32/winsock/ipproto-tcp-socket-options).

On Java 8, JSch cannot use Ed25519 or Curve25519 without an additional compatible cryptographic provider. Use an RSA key/server configuration supported by JSch's defaults, or add a suitable provider when those algorithms are required.

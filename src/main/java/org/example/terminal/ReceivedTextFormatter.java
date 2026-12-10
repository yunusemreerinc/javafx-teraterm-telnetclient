package org.example.terminal;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** Adds one receive timestamp per line, even when a line spans network reads. */
final class ReceivedTextFormatter {
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private boolean lineStart = true;
    private boolean afterCarriageReturn;

    String format(String text, LocalDateTime receivedAt) {
        StringBuilder formatted = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            if (character == '\n' && afterCarriageReturn) {
                afterCarriageReturn = false;
                continue;
            }
            afterCarriageReturn = character == '\r';
            if (lineStart) {
                formatted.append('[').append(TIMESTAMP.format(receivedAt)).append("] ");
                lineStart = false;
            }
            if (character == '\r' || character == '\n') {
                formatted.append('\n');
                lineStart = true;
            } else {
                formatted.append(character);
            }
        }
        return formatted.toString();
    }

    void reset() { lineStart = true; afterCarriageReturn = false; }
}

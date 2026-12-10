package org.example.terminal;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReceivedTextFormatterTest {
    private final LocalDateTime first = LocalDateTime.of(2026, 12, 2, 20, 4, 5);

    @Test void timestampsEachLineIncludingSeconds() {
        ReceivedTextFormatter formatter = new ReceivedTextFormatter();
        assertEquals("[2026-12-02 20:04:05] one\n[2026-12-02 20:04:05] two\n", formatter.format("one\ntwo\n", first));
    }
    @Test void fragmentedLineKeepsItsFirstReceiveTime() {
        ReceivedTextFormatter formatter = new ReceivedTextFormatter();
        String result = formatter.format("par", first) + formatter.format("tial\nnext", first.plusSeconds(2));
        assertEquals("[2026-12-02 20:04:05] partial\n[2026-12-02 20:04:07] next", result);
    }
    @Test void handlesCrLfSplitBetweenReadsAndStandaloneCr() {
        ReceivedTextFormatter formatter = new ReceivedTextFormatter();
        String result = formatter.format("one\r", first) + formatter.format("\ntwo\rthree", first.plusSeconds(1));
        assertEquals("[2026-12-02 20:04:05] one\n[2026-12-02 20:04:06] two\n[2026-12-02 20:04:06] three", result);
    }
    @Test void resetStartsFreshTimestampAndEmptyInputAddsNothing() {
        ReceivedTextFormatter formatter = new ReceivedTextFormatter();
        assertEquals("", formatter.format("", first));
        formatter.format("old\r", first);
        formatter.reset();
        assertEquals("[2026-12-02 20:04:06] \n", formatter.format("\n", first.plusSeconds(1)));
    }
}

package local.mesh.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;

import static local.mesh.web.MessageView.DELIVERED;
import static local.mesh.web.MessageView.SENDING;
import static local.mesh.web.MessageView.UNCONFIRMED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MessageStoreTest {

    private static final long NOW = 1_767_000_000_000L;
    private static final long HOUR = 3_600_000L;

    private final JsonMapper mapper = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    @TempDir
    Path dir;

    private static MessageView received(long id, long time) {
        return new MessageView(id, time, "!1234abcd", "Test Handheld", "^all", "LongFast", 0, "LongFast",
                "radio check", false, false, false, false, 3, 5.8f, -46, null, null);
    }

    private static MessageView sent(long id, long time, String status) {
        return new MessageView(id, time, "!00000001", "you", "!1234abcd", "Test Handheld", 0, "LongFast",
                "hello", true, true, true, false, null, null, null, status, null);
    }

    @Test
    void roundTripKeepsRecentMessagesOnly() {
        Path file = dir.resolve("data/messages.json"); // the folder doesn't exist yet
        MessageStore store = new MessageStore(file, Duration.ofHours(48), mapper);
        store.save(List.of(
                received(1, NOW - 50 * HOUR),          // too old: dropped
                received(2, NOW - HOUR),
                sent(3, NOW - HOUR, DELIVERED),
                sent(4, NOW - 60_000, SENDING)), NOW);

        List<MessageView> loaded = store.load(NOW);
        assertEquals(List.of(2L, 3L, 4L), loaded.stream().map(MessageView::id).toList());
        assertEquals(received(2, NOW - HOUR), loaded.get(0), "every field survives the round trip");
        assertEquals(DELIVERED, loaded.get(1).delivery());
        // the radio will never report on a message sent by the previous run
        assertEquals(UNCONFIRMED, loaded.get(2).delivery());

        // a day later the rest age out too
        assertEquals(List.of(), store.load(NOW + 48 * HOUR));
    }

    @Test
    void fileIsPrivate() throws Exception {
        Path file = dir.resolve("messages.json");
        new MessageStore(file, Duration.ofHours(48), mapper).save(List.of(received(1, NOW)), NOW);
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        try (var files = Files.list(dir)) {
            assertEquals(List.of(file), files.toList(), "no temp files left behind");
        }
    }

    @Test
    void missingOrBrokenFileStartsEmpty() throws Exception {
        Path file = dir.resolve("messages.json");
        MessageStore store = new MessageStore(file, Duration.ofHours(48), mapper);
        assertTrue(store.load(NOW).isEmpty());
        Files.writeString(file, "{ not json");
        assertTrue(store.load(NOW).isEmpty());
    }

    @Test
    void olderFilesWithoutNewFieldsStillLoad() throws Exception {
        Path file = dir.resolve("messages.json");
        Files.writeString(file, """
                [{"id":9,"time":%d,"fromId":"!1234abcd","fromName":"Test Handheld","toId":"^all",
                  "toName":"LongFast","channel":0,"channelName":"LongFast","text":"hi","outgoing":false,
                  "direct":false,"secure":false,"viaMqtt":false,"someFutureField":1}]
                """.formatted(NOW));
        MessageView m = new MessageStore(file, Duration.ofHours(48), mapper).load(NOW).getFirst();
        assertEquals("hi", m.text());
        assertNull(m.snr());
    }
}

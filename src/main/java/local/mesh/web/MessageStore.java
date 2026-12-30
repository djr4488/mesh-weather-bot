package local.mesh.web;

import org.jboss.logging.Logger;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;

import static local.mesh.web.MessageView.SENDING;
import static local.mesh.web.MessageView.UNCONFIRMED;

/**
 * Keeps the last day or two of messages in a small JSON file, so the web page still shows them after a
 * restart. Older messages are dropped on every save and load. The file holds DM text, so it is readable
 * by the bot's user only.
 */
class MessageStore {

    private static final Logger LOG = Logger.getLogger(MessageStore.class);
    private static final TypeReference<List<MessageView>> LIST = new TypeReference<>() {
    };

    private final Path file;
    private final Duration keep;
    private final ObjectMapper mapper;

    MessageStore(Path file, Duration keep, ObjectMapper mapper) {
        this.file = file;
        this.keep = keep;
        this.mapper = mapper;
    }

    /**
     * Messages saved by the last run that are still recent, oldest first. Any still waiting for a delivery
     * report never get one now (the radio reports to the connection that sent them), so they become
     * "unconfirmed". A missing or unreadable file gives an empty list.
     */
    List<MessageView> load(long nowMillis) {
        if (!Files.exists(file)) {
            return List.of();
        }
        try {
            List<MessageView> saved = mapper.readValue(Files.readString(file), LIST);
            List<MessageView> recent = saved.stream()
                    .filter(m -> isRecent(m, nowMillis))
                    .map(m -> SENDING.equals(m.delivery())
                            ? m.withDelivery(UNCONFIRMED, "the bot restarted before the radio reported back")
                            : m)
                    .toList();
            LOG.infof("Loaded %d recent messages from %s", recent.size(), file);
            return recent;
        } catch (IOException | JacksonException e) {
            LOG.warnf("Could not read message history %s, starting empty: %s", file, e.getMessage());
            return List.of();
        }
    }

    /** Writes the recent part of {@code messages}, replacing the file in one step so a crash can't corrupt it. */
    void save(List<MessageView> messages, long nowMillis) {
        List<MessageView> recent = messages.stream().filter(m -> isRecent(m, nowMillis)).toList();
        try {
            Path dir = file.toAbsolutePath().getParent();
            Files.createDirectories(dir);
            Path tmp = Files.createTempFile(dir, "messages", ".tmp");
            try {
                restrictToOwner(tmp);
                Files.writeString(tmp, mapper.writeValueAsString(recent));
                move(tmp);
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException | JacksonException e) {
            LOG.warnf("Could not save message history to %s: %s", file, e.getMessage());
        }
    }

    private boolean isRecent(MessageView m, long nowMillis) {
        return m.time() >= nowMillis - keep.toMillis();
    }

    private void move(Path tmp) throws IOException {
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void restrictToOwner(Path p) {
        try {
            Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException | IOException e) {
            // not a POSIX file system (e.g. Windows); temp files are private to the user there anyway
        }
    }
}

package com.jkbootup.metrics.router;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

/** Keeps the state in one file that is replaced as a whole. A few hundred alerts are a few hundred kilobytes; a database would be more to run than to gain. */
final class StateFile {
    static final ObjectMapper JSON = new ObjectMapper().setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.PUBLIC_ONLY);

    private final Path file;
    private byte[] last = {};

    StateFile(Path file) {
        this.file = file;
    }

    State load() throws IOException {
        return Files.exists(file) ? JSON.readValue(file.toFile(), State.class) : new State();
    }

    synchronized void saveIfChanged(Router router) throws IOException {
        byte[] now = router.read(s -> {
            try {
                return JSON.writeValueAsBytes(s);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        if (Arrays.equals(now, last)) return;
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.write(tmp, now);
        try (FileChannel c = FileChannel.open(tmp, StandardOpenOption.WRITE)) {
            c.force(true);
        }
        Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE);
        last = now;
    }
}

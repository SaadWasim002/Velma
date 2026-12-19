package com.velma.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SnapshotStoreTest {
    @Test
    void detectsTamperingAndRejectsOverwrites(@TempDir Path root) throws IOException {
        SnapshotStore store = new SnapshotStore(root);
        UUID id = UUID.randomUUID();
        Snapshot snapshot = new Snapshot(id, new Snapshot.Window(1, 2, List.of(), List.of()),
                new Snapshot.Window(2, 3, List.of(), List.of()));
        store.save(snapshot);
        assertThrows(IOException.class, () -> store.save(snapshot));
        assertEquals(snapshot, store.load(id));
        Files.writeString(root.resolve(id.toString()).resolve("snapshot.json"), "{}");
        assertThrows(IOException.class, () -> store.load(id));
    }
}

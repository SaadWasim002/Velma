package com.velma.core;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

public final class SnapshotStore {
    private final ObjectMapper mapper = new ObjectMapper();
    private final Path root;

    public SnapshotStore(Path root) {
        this.root = root;
    }

    public void save(Snapshot snapshot) throws IOException {
        Files.createDirectories(root);
        Path target = root.resolve(snapshot.incidentId().toString());
        Path staging = Files.createTempDirectory(root, ".writing-");
        try {
            byte[] bytes = mapper.writeValueAsBytes(snapshot);
            Files.write(staging.resolve("snapshot.json"), bytes);
            Files.writeString(staging.resolve("snapshot.sha256"), checksum(bytes) + "\n");
            Files.move(staging, target);
        } finally {
            Files.deleteIfExists(staging.resolve("snapshot.json"));
            Files.deleteIfExists(staging.resolve("snapshot.sha256"));
            Files.deleteIfExists(staging);
        }
    }

    public Snapshot load(UUID id) throws IOException {
        Path directory = root.resolve(id.toString());
        byte[] bytes = Files.readAllBytes(directory.resolve("snapshot.json"));
        if (!checksum(bytes).equals(Files.readString(directory.resolve("snapshot.sha256")).trim())) {
            throw new IOException("Checksum mismatch for " + id);
        }
        Snapshot snapshot = mapper.readValue(bytes, Snapshot.class);
        if (!id.equals(snapshot.incidentId())) throw new IOException("Unexpected incident ID");
        return snapshot;
    }

    private static String checksum(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

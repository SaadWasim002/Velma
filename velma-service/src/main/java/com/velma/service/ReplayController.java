package com.velma.service;

import com.velma.core.Snapshot;
import com.velma.core.Snapshot.Span;
import com.velma.core.Snapshot.Trace;
import com.velma.core.Snapshot.Window;
import com.velma.core.SnapshotStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

@RestController
@RequestMapping("/v1/incidents")
class ReplayController {
    private final Path directory;
    private final SnapshotStore store;

    ReplayController(@Value("${velma.captures}") Path directory) {
        this.directory = directory;
        this.store = new SnapshotStore(directory);
    }

    @GetMapping
    List<String> list() throws IOException {
        if (Files.notExists(directory)) return List.of();
        try (var entries = Files.list(directory)) {
            return entries.filter(p -> Files.isRegularFile(p.resolve("snapshot.json")))
                    .map(p -> p.getFileName().toString())
                    .filter(name -> name.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}"))
                    .sorted().toList();
        }
    }

    @GetMapping("/{id}")
    Snapshot snapshot(@PathVariable UUID id) {
        if (Files.notExists(directory.resolve(id.toString()))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown incident");
        }
        try {
            return store.load(id);
        } catch (IOException | IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Unreadable or damaged snapshot", e);
        }
    }

    @GetMapping("/{id}/traces/{traceId}")
    Trace trace(@PathVariable UUID id, @PathVariable String traceId) {
        var data = snapshot(id);
        return Stream.concat(data.reference().traces().stream(), data.observation().traces().stream())
                .filter(t -> t.traceId().equals(traceId)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown trace"));
    }

    @GetMapping("/{id}/traces/{traceId}/spans/{spanId}")
    Span span(@PathVariable UUID id, @PathVariable String traceId, @PathVariable String spanId) {
        return trace(id, traceId).spans().stream().filter(s -> s.spanId().equals(spanId)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown span"));
    }

    record Replay(UUID incidentId, WindowSummary reference, WindowSummary observation) {}

    @GetMapping("/{id}/replay")
    Replay replay(@PathVariable UUID id) {
        var incident = snapshot(id);
        return new Replay(id, WindowSummary.of(incident.reference()), WindowSummary.of(incident.observation()));
    }
}

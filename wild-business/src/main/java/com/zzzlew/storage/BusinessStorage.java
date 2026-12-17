package com.zzzlew.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.zzzlew.utils.JsonData;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Comparator;

@Component
public class BusinessStorage {
    private final Path root;
    private final JsonData json;

    public BusinessStorage(@Value("${wild.storage.root:storage}") String directory, JsonData json) {
        root = Path.of(directory).toAbsolutePath().normalize();
        this.json = json;
    }

    public Path assets() {
        return root.resolve("assets");
    }

    public Path catalog() {
        return root.resolve("item_catalog");
    }

    public boolean ready() {
        return Files.isDirectory(root) ? Files.isWritable(root)
                : root.getParent() != null && Files.isDirectory(root.getParent()) && Files.isWritable(root.getParent());
    }

    public JsonNode read(Path path) throws IOException {
        return json.read(Files.readString(path, StandardCharsets.UTF_8));
    }

    public void writeAtomic(Path path, JsonNode data) throws IOException {
        Path temporary = Files.createTempFile(path.getParent(), ".writing-", ".tmp");
        try {
            Files.writeString(temporary, json.write(data), StandardCharsets.UTF_8);
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public void removeTemporaryDirectory(Path directory) throws IOException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (var files = Files.walk(directory)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(file);
            }
        }
    }
}

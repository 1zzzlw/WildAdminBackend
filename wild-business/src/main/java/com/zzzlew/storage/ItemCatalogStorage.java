package com.zzzlew.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.utils.JsonData;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
public class ItemCatalogStorage {
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");
    private final BusinessStorage storage;
    private final JsonData json;

    public List<ObjectNode> entries() throws IOException {
        Map<String, ObjectNode> entries = new TreeMap<>();
        addEntries(entries, builtinManifest(), "builtin");
        addEntries(entries, importedManifest(), "imported");
        return List.copyOf(entries.values());
    }

    public JsonNode get(String id) throws IOException {
        validateId(id);
        Path existing = storage.catalog().resolve("items").resolve(id + ".wild");
        if (Files.isRegularFile(existing, LinkOption.NOFOLLOW_LINKS)) {
            return storage.read(existing);
        }
        ClassPathResource builtin = new ClassPathResource("item_catalog/items/" + id + ".wild");
        if (builtin.exists()) {
            return read(builtin);
        }
        Path imported = importedDirectory().resolve(id + ".wild");
        if (contains(importedManifest(), id) && Files.isRegularFile(imported, LinkOption.NOFOLLOW_LINKS)) {
            return storage.read(imported);
        }
        throw new BusinessException(404, "没有物品 " + id);
    }

    public synchronized ObjectNode store(ObjectNode blueprint, String name, String requested, double[] footprint)
            throws IOException {
        Path directory = importedDirectory();
        Files.createDirectories(directory);
        try (FileChannel channel = FileChannel.open(directory.resolve(".catalog.lock"), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE); FileLock ignored = channel.lock()) {
            Set<String> used = new HashSet<>();
            for (ObjectNode entry : entries()) {
                used.add(entry.path("id").asText());
            }
            String id = allocate(requested, name, used, directory);
            Path target = directory.resolve(id + ".wild");
            ObjectNode manifest = importedManifest();
            JsonNode meta = blueprint.path("meta");
            String category = meta.path("category").asText("");
            JsonNode geometry = blueprint.path("geometry");
            ObjectNode entry = json.object().put("id", id).put("name", name)
                    .put("category", category.isEmpty() ? "imported" : category)
                    .put("parts", geometry.path("elements").size() + geometry.path("instances").size())
                    .put("file", "imported/" + id + ".wild").put("needsReview", false);
            ArrayNode tags = entry.putArray("tags");
            for (JsonNode tag : meta.path("tags")) {
                if (tags.size() == 12) {
                    break;
                }
                tags.add(tag.isValueNode() ? tag.asText() : json.write(tag));
            }
            ArrayNode dimensions = entry.putArray("footprint");
            for (double axis : footprint) {
                dimensions.add(axis);
            }
            List<JsonNode> rows = new ArrayList<>();
            manifest.path("items").forEach(rows::add);
            rows.add(entry);
            rows.sort(Comparator.comparing(row -> row.path("id").asText()));
            manifest.putArray("items").addAll(rows);
            storage.writeAtomic(target, blueprint);
            try {
                storage.writeAtomic(directory.resolve("manifest.json"), manifest);
            } catch (IOException error) {
                Files.deleteIfExists(target);
                throw error;
            }
            return entry;
        }
    }

    public synchronized void delete(String id) throws IOException {
        validateId(id);
        Path directory = importedDirectory();
        Path file = directory.resolve(id + ".wild");
        if (!Files.isDirectory(directory)) {
            throw new BusinessException(404, "只能删除用户导入的物品");
        }
        try (FileChannel channel = FileChannel.open(directory.resolve(".catalog.lock"), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE); FileLock ignored = channel.lock()) {
            ObjectNode manifest = importedManifest();
            if (contains(builtinManifest(), id) || !contains(manifest, id)) {
                throw new BusinessException(404, "只能删除用户导入的物品");
            }
            ArrayNode entries = (ArrayNode) manifest.path("items");
            for (int i = 0; i < entries.size(); i++) {
                if (id.equals(entries.get(i).path("id").asText())) {
                    entries.remove(i);
                    break;
                }
            }
            storage.writeAtomic(directory.resolve("manifest.json"), manifest);
            Files.deleteIfExists(file);
        }
    }

    private void addEntries(Map<String, ObjectNode> output, JsonNode manifest, String source) {
        for (JsonNode node : manifest.path("items")) {
            if (node instanceof ObjectNode object && ID.matcher(node.path("id").asText()).matches()) {
                output.putIfAbsent(node.path("id").asText(), object.deepCopy().put("source", source));
            }
        }
    }

    private boolean contains(JsonNode manifest, String id) {
        for (JsonNode item : manifest.path("items")) {
            if (id.equals(item.path("id").asText())) {
                return true;
            }
        }
        return false;
    }

    private JsonNode builtinManifest() throws IOException {
        Path manifest = storage.catalog().resolve("manifest.json");
        if (Files.isRegularFile(manifest)) {
            return storage.read(manifest);
        }
        return read(new ClassPathResource("item_catalog/manifest.json"));
    }

    private ObjectNode importedManifest() throws IOException {
        Path path = importedDirectory().resolve("manifest.json");
        if (!Files.isRegularFile(path)) {
            ObjectNode empty = json.object().put("version", "1.0");
            empty.putArray("items");
            return empty;
        }
        JsonNode manifest = storage.read(path);
        if (!(manifest instanceof ObjectNode data) || !data.path("items").isArray()) {
            throw new IOException("用户物品清单格式无效");
        }
        return data;
    }

    private JsonNode read(ClassPathResource resource) throws IOException {
        try (var stream = resource.getInputStream()) {
            return json.read(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private Path importedDirectory() {
        return storage.catalog().resolve("imported");
    }

    private static String allocate(String requested, String name, Set<String> used, Path directory) {
        String base = requested;
        if (!ID.matcher(base).matches()) {
            base = Normalizer.normalize(name, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT)
                    .replaceAll("[^\\x00-\\x7F]", "").replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
            if (base.isEmpty()) {
                int sequence = 1;
                while (taken("item_" + sequence, used, directory)) {
                    sequence++;
                }
                return "item_" + sequence;
            }
            base = base.substring(0, Math.min(48, base.length()));
        }
        if (!taken(base, used, directory)) {
            return base;
        }
        for (int i = 2; ; i++) {
            String suffix = "_" + i;
            String candidate = base.substring(0, Math.min(base.length(), 64 - suffix.length())) + suffix;
            if (!taken(candidate, used, directory)) {
                return candidate;
            }
        }
    }

    private static boolean taken(String id, Set<String> used, Path directory) {
        return used.contains(id) || Files.exists(directory.resolve(id + ".wild"), LinkOption.NOFOLLOW_LINKS);
    }

    private static void validateId(String id) {
        if (!ID.matcher(id).matches()) {
            throw new BusinessException(400, "物品 id 不合法");
        }
    }
}

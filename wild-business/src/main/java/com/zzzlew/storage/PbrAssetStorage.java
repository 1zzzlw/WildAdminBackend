package com.zzzlew.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.utils.JsonData;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

@Slf4j
@Component
public class PbrAssetStorage {
    public static final List<String> CHANNELS = List.of("baseColor", "normal", "roughness", "metalness", "ambientOcclusion");
    private static final List<String> EXTENSIONS = List.of(".png", ".jpg", ".webp");
    private static final Pattern ID = Pattern.compile("pbr_[0-9a-f]{24}");
    private static final String HIDDEN = ".library-hidden";

    public record Texture(String filename, String mime, String hash, byte[] bytes) {
    }

    public record FileEntry(Path path, String mime) {
    }

    private final BusinessStorage storage;
    private final JsonData json;
    private final String publicBase;

    public PbrAssetStorage(BusinessStorage storage, JsonData json,
                           @Value("${wild.storage.assets-public-url:/api/assets}") String publicBase) {
        this.storage = storage;
        this.json = json;
        this.publicBase = publicBase.replaceFirst("/+$", "");
    }

    public List<JsonNode> list() throws IOException {
        Path root = storage.assets();
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        List<JsonNode> manifests = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(root, "pbr_*")) {
            for (Path directory : entries) {
                String id = directory.getFileName().toString();
                if (!ID.matcher(id).matches() || Files.exists(directory.resolve(HIDDEN))) {
                    continue;
                }
                try {
                    manifests.add(get(id));
                } catch (IOException | BusinessException | IllegalStateException error) {
                    log.debug("跳过不可读取的资产 {}", id);
                }
            }
        }
        manifests.sort(Comparator.comparing((JsonNode row) -> row.path("createdAt").asText()).reversed());
        return manifests;
    }

    public ObjectNode register(String id, ObjectNode manifest, Map<String, Texture> textures) throws IOException {
        Path root = storage.assets();
        Files.createDirectories(root);
        Path target = directory(id);
        if (Files.isRegularFile(target.resolve("manifest.json"), LinkOption.NOFOLLOW_LINKS)) {
            return reveal(id, target);
        }
        Path stage = Files.createTempDirectory(root, ".pbr-");
        try {
            ObjectNode maps = manifest.putObject("maps");
            for (Map.Entry<String, Texture> entry : textures.entrySet()) {
                String channel = entry.getKey();
                Texture texture = entry.getValue();
                Files.write(stage.resolve(texture.filename()), texture.bytes());
                maps.putObject(channel).put("encoding", "url").put("uri", url(id, texture.filename()))
                        .put("mimeType", texture.mime()).put("sha256", texture.hash())
                        .put("byteSize", texture.bytes().length).put("colorSpace", "baseColor".equals(channel) ? "srgb" : "linear");
            }
            manifest.put("createdAt", Instant.now().toString());
            storage.writeAtomic(stage.resolve("manifest.json"), manifest);
            try {
                Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (FileSystemException error) {
                if (!Files.isRegularFile(target.resolve("manifest.json"), LinkOption.NOFOLLOW_LINKS)) {
                    throw error;
                }
                return reveal(id, target);
            }
            return manifest;
        } finally {
            storage.removeTemporaryDirectory(stage);
        }
    }

    private ObjectNode reveal(String id, Path directory) throws IOException {
        Files.deleteIfExists(directory.resolve(HIDDEN));
        return get(id);
    }

    public ObjectNode get(String id) throws IOException {
        Path directory = directory(id);
        Path file = directory.resolve("manifest.json");
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new BusinessException(404, "资产不存在");
        }
        JsonNode data = storage.read(file);
        if (!(data instanceof ObjectNode manifest)) {
            throw new BusinessException(422, "资产 manifest 必须是对象");
        }
        manifest.put("assetId", id);
        if (!manifest.has("kind")) {
            manifest.put("kind", "pbr_texture_set");
        }
        ObjectNode classification = objectField(manifest, "classification");
        if (!classification.has("materialClass")) {
            classification.put("materialClass", "other");
        }
        for (String key : List.of("tags", "recommendedRoles")) {
            if (!classification.path(key).isArray()) {
                classification.putArray(key);
            }
        }
        ObjectNode defaults = objectField(manifest, "defaults");
        defaults.setAll(mergeDefaults(defaults));
        if (!manifest.has("realWorldSizeMeters")) {
            manifest.putArray("realWorldSizeMeters").add(1.0).add(1.0);
        }
        if (manifest.get("maps") instanceof ObjectNode existing) {
            ObjectNode maps = json.object();
            for (String channel : CHANNELS) {
                if (existing.get(channel) instanceof ObjectNode map) {
                    for (String extension : EXTENSIONS) {
                        String name = channel + extension;
                        if (Files.isRegularFile(directory.resolve(name), LinkOption.NOFOLLOW_LINKS)) {
                            map.put("uri", url(id, name));
                            break;
                        }
                    }
                    maps.set(channel, map);
                }
            }
            manifest.set("maps", maps);
        }
        return manifest;
    }

    private ObjectNode mergeDefaults(ObjectNode values) {
        ObjectNode defaults = json.object().put("roughness", 0.8).put("metallic", 0.0).put("normalScale", 1.0);
        defaults.putArray("baseColorTint").add(1.0).add(1.0).add(1.0);
        defaults.putArray("uvScale").add(1.0).add(1.0);
        return defaults.setAll(values);
    }

    private ObjectNode objectField(ObjectNode data, String key) {
        return data.get(key) instanceof ObjectNode object ? object : data.putObject(key);
    }

    public void hide(String id) throws IOException {
        get(id);
        Files.write(directory(id).resolve(HIDDEN), new byte[0], StandardOpenOption.CREATE, StandardOpenOption.WRITE);
    }

    public FileEntry file(String id, String filename) throws IOException {
        Path directory = directory(id);
        boolean valid = CHANNELS.stream().anyMatch(channel -> EXTENSIONS.stream().anyMatch(ext -> filename.equals(channel + ext)));
        if (!valid) {
            throw new BusinessException(400, "不允许访问该资产文件");
        }
        ObjectNode manifest = get(id);
        Path path = directory.resolve(filename);
        for (JsonNode map : manifest.path("maps")) {
            if (map.path("uri").asText().endsWith("/" + filename)
                    && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                return new FileEntry(path, map.path("mimeType").asText("application/octet-stream"));
            }
        }
        throw new BusinessException(404, "资产文件不存在");
    }

    private Path directory(String id) {
        if (!ID.matcher(id).matches()) {
            throw new BusinessException(400, "assetId 格式无效");
        }
        Path path = storage.assets().resolve(id);
        if (Files.isSymbolicLink(path)) {
            throw new BusinessException(400, "资产路径越界");
        }
        return path;
    }

    private String url(String id, String filename) {
        return publicBase + "/" + id + "/files/" + filename;
    }
}

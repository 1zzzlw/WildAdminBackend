package com.zzzlew.server.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zzzlew.domain.dto.PbrUploadDTO;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.server.AssetService;
import com.zzzlew.storage.PbrAssetStorage;
import com.zzzlew.utils.JsonData;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.*;

@Service
@RequiredArgsConstructor
public class AssetServiceImpl implements AssetService {
    private static final int MAX_TEXTURE = 20 * 1024 * 1024;
    private static final int MAX_TOTAL = 80 * 1024 * 1024;
    private static final Set<String> CLASSES = Set.of("stone", "concrete", "brick", "wood", "metal", "plaster",
            "tile", "fabric", "other");
    private static final Set<String> ROLES = Set.of("facade_primary", "facade_secondary", "structure", "floor",
            "frame", "door", "roof", "ground", "accent");
    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
    private static final byte[] JPEG = {(byte) 0xff, (byte) 0xd8, (byte) 0xff};

    private final PbrAssetStorage assets;
    private final JsonData json;

    @Override
    public Map<String, Object> upload(PbrUploadDTO input) throws IOException {
        String name = text(input.name(), "name", 120);
        String material = input.materialName().isEmpty() ? name : input.materialName().strip();
        if (material.isEmpty()) {
            throw new BusinessException(422, "materialName 不能为空");
        }
        String license = text(input.license(), "license", 100);
        String source = text(input.sourceType(), "source_type", 60);
        String materialClass = input.materialClass().isEmpty() ? "other" : input.materialClass().strip().toLowerCase(Locale.ROOT);
        List<String> tags = terms(input.tags(), "tags");
        List<String> roles = terms(input.recommendedRoles(), "recommended_roles");
        if (!CLASSES.contains(materialClass) || !ROLES.containsAll(roles)) {
            throw new BusinessException(422, "材质类别或推荐角色无效");
        }
        bounded(input.roughness(), 0, 1, "roughness");
        bounded(input.metallic(), 0, 1, "metallic");
        bounded(input.normalScale(), 0, 4, "normal_scale");
        input.colorTint().forEach(value -> bounded(value, 0, 1, "base_color_tint"));
        input.uvScale().forEach(value -> positive(value, "uv_scale"));
        input.realWorldSize().forEach(value -> positive(value, "real_world_size_meters"));
        if (!input.textures().containsKey("baseColor")) {
            throw new BusinessException(422, "base_color 为必填文件");
        }

        ObjectNode defaults = json.object().put("roughness", input.roughness()).put("metallic", input.metallic())
                .put("normalScale", input.normalScale());
        var tint = defaults.putArray("baseColorTint");
        input.colorTint().forEach(tint::add);
        var uv = defaults.putArray("uvScale");
        input.uvScale().forEach(uv::add);
        ObjectNode identity = defaults.deepCopy();
        var realSize = identity.putArray("realWorldSizeMeters");
        input.realWorldSize().forEach(realSize::add);
        Map<String, PbrAssetStorage.Texture> textures = new LinkedHashMap<>();
        List<String> identityParts = new ArrayList<>();
        int bytes = 0;
        for (String channel : PbrAssetStorage.CHANNELS) {
            PbrUploadDTO.Texture upload = input.textures().get(channel);
            if (upload == null) {
                continue;
            }
            bytes += upload.data().length;
            if (upload.data().length > MAX_TEXTURE || bytes > MAX_TOTAL) {
                throw new BusinessException(413, "纹理文件超过大小限制");
            }
            PbrAssetStorage.Texture texture = texture(channel, upload);
            textures.put(channel, texture);
            identityParts.add(channel + ":" + texture.hash());
        }

        identityParts.add(json.canonical(identity));
        String hash = JsonData.sha256(String.join("\n", identityParts));
        String id = "pbr_" + hash.substring(0, 24);
        ObjectNode manifest = json.object().put("schemaVersion", "1.0").put("assetId", id)
                .put("kind", "pbr_texture_set").put("name", name).put("contentHash", "sha256:" + hash).put("license", license);
        ObjectNode sourceNode = manifest.putObject("source").put("type", source);
        if (input.sourceUri() != null && !input.sourceUri().isBlank()) {
            sourceNode.put("uri", input.sourceUri().strip());
        }
        ObjectNode classification = manifest.putObject("classification").put("materialClass", materialClass);
        var tagValues = classification.putArray("tags");
        tags.forEach(tagValues::add);
        var roleValues = classification.putArray("recommendedRoles");
        roles.forEach(roleValues::add);
        manifest.set("defaults", defaults);
        manifest.set("realWorldSizeMeters", realSize);

        JsonNode asset = assets.register(id, manifest, textures);
        ObjectNode materialSettings = defaults.deepCopy().put("textureSet", id).put("albedo", 1)
                .put("lightingCondition", "D65_noon");
        materialSettings.set("baseColor", materialSettings.remove("baseColorTint"));
        Map<String, Object> patch = Map.of("type", "scene_patch", "patch_id", "asset_" + id,
                "base_revision", input.baseRevision(), "source", "user", "mode", "apply",
                "requires_confirmation", false, "summary", "入库并注册 PBR 材质 " + material,
                "operations", List.of(Map.of("op", "upsert_asset", "asset_id", id, "asset", asset),
                        Map.of("op", "upsert_material", "name", material, "material", materialSettings)));
        return Map.of("asset", asset, "patch", patch, "trace", List.of(
                Map.of("node", "extract_material_intent", "status", "done"),
                Map.of("node", "validate_asset", "status", "done", "detail", textures.size() + " 个纹理通道"),
                Map.of("node", "register_asset", "status", "done", "detail", id),
                Map.of("node", "propose_wild_patch", "status", "done", "detail", "2 个操作")
        ));
    }

    @Override
    public List<JsonNode> list() throws IOException {
        return assets.list();
    }

    @Override
    public JsonNode get(String assetId) throws IOException {
        return assets.get(assetId);
    }

    @Override
    public void hide(String assetId) throws IOException {
        assets.hide(assetId);
    }

    @Override
    public PbrAssetStorage.FileEntry file(String assetId, String filename) throws IOException {
        return assets.file(assetId, filename);
    }

    private static String text(String value, String field, int limit) {
        String normalized = value.strip();
        if (normalized.isEmpty() || normalized.codePointCount(0, normalized.length()) > limit) {
            throw new BusinessException(422, field + " 不能为空，最长 " + limit + " 个字符");
        }
        return normalized;
    }

    private static List<String> terms(String raw, String field) {
        Set<String> output = new LinkedHashSet<>();
        for (String term : raw.replace('，', ',').split(",")) {
            String normalized = term.strip().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "_")
                    .replaceAll("^_+|_+$", "");
            if (!normalized.isEmpty()) {
                if (normalized.length() > 40) {
                    throw new BusinessException(422, field + " 单项最长 40 个字符");
                }
                output.add(normalized);
            }
        }
        if (output.size() > 12) {
            throw new BusinessException(422, field + " 最多 12 项");
        }
        return List.copyOf(output);
    }

    private static void bounded(double value, double min, double max, String field) {
        if (!Double.isFinite(value) || value < min || value > max) {
            throw new BusinessException(422, field + " 超出范围");
        }
    }

    private static void positive(double value, String field) {
        if (!(value > 0 && value <= 1000)) {
            throw new BusinessException(422, field + " 必须是 0–1000 的正数");
        }
    }

    private static PbrAssetStorage.Texture texture(String channel, PbrUploadDTO.Texture upload) {
        byte[] data = upload.data();
        String extension;
        String mime;
        if (data.length >= PNG.length && Arrays.equals(data, 0, PNG.length, PNG, 0, PNG.length)) {
            extension = ".png";
            mime = "image/png";
        } else if (data.length >= JPEG.length && Arrays.equals(data, 0, JPEG.length, JPEG, 0, JPEG.length)) {
            extension = ".jpg";
            mime = "image/jpeg";
        } else if (data.length >= 12 && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
            extension = ".webp";
            mime = "image/webp";
        } else {
            throw new BusinessException(422, "纹理文件必须是 PNG、JPEG 或 WebP 图片");
        }
        String declared = upload.contentType();
        if (declared != null && !declared.isEmpty() && !mime.equalsIgnoreCase(declared) && !"image/jpg".equalsIgnoreCase(declared)) {
            throw new BusinessException(422, channel + " 声明类型与文件内容不一致");
        }
        return new PbrAssetStorage.Texture(channel + extension, mime, JsonData.sha256(data), data);
    }
}

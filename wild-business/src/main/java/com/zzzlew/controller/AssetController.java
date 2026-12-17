package com.zzzlew.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.zzzlew.domain.dto.PbrUploadDTO;
import com.zzzlew.server.AssetService;
import com.zzzlew.storage.PbrAssetStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/assets")
@RequiredArgsConstructor
public class AssetController {
    private static final String IMMUTABLE = "public, max-age=31536000, immutable";
    private final AssetService assets;

    @PostMapping(value = "/pbr", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> upload(
            @RequestParam String name, @RequestParam("material_name") String material,
            @RequestParam String license, @RequestParam(name = "base_revision", defaultValue = "1") int revision,
            @RequestParam(name = "source_type", defaultValue = "local_upload") String type,
            @RequestParam(name = "source_uri", required = false) String uri,
            @RequestParam(defaultValue = "0.8") double roughness, @RequestParam(defaultValue = "0") double metallic,
            @RequestParam(name = "color_tint_r", defaultValue = "1") double red,
            @RequestParam(name = "color_tint_g", defaultValue = "1") double green,
            @RequestParam(name = "color_tint_b", defaultValue = "1") double blue,
            @RequestParam(name = "normal_scale", defaultValue = "1") double normalScale,
            @RequestParam(name = "uv_scale_x", defaultValue = "1") double uvX,
            @RequestParam(name = "uv_scale_y", defaultValue = "1") double uvY,
            @RequestParam(name = "material_class", defaultValue = "other") String materialClass,
            @RequestParam(defaultValue = "") String tags,
            @RequestParam(name = "recommended_roles", defaultValue = "") String roles,
            @RequestParam(name = "real_world_width", defaultValue = "1") double width,
            @RequestParam(name = "real_world_height", defaultValue = "1") double height,
            @RequestPart(name = "base_color", required = false) MultipartFile baseColor,
            @RequestPart(required = false) MultipartFile normal,
            @RequestPart(name = "roughness_map", required = false) MultipartFile roughnessMap,
            @RequestPart(name = "metalness_map", required = false) MultipartFile metalness,
            @RequestPart(name = "ambient_occlusion", required = false) MultipartFile ao) throws IOException {
        Map<String, PbrUploadDTO.Texture> maps = new LinkedHashMap<>();
        add(maps, "baseColor", baseColor);
        add(maps, "normal", normal);
        add(maps, "roughness", roughnessMap);
        add(maps, "metalness", metalness);
        add(maps, "ambientOcclusion", ao);
        return assets.upload(new PbrUploadDTO(name, material, license, revision, type, uri, roughness, metallic,
                List.of(red, green, blue), normalScale, List.of(uvX, uvY), materialClass, tags, roles,
                List.of(width, height), maps));
    }

    @GetMapping
    public ResponseEntity<List<JsonNode>> list() throws IOException {
        return ResponseEntity.ok().header("Cache-Control", "no-store, max-age=0").body(assets.list());
    }

    @GetMapping("/{id}")
    public ResponseEntity<JsonNode> get(@PathVariable String id) throws IOException {
        return ResponseEntity.ok().header("Cache-Control", IMMUTABLE).body(assets.get(id));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void hide(@PathVariable String id) throws IOException {
        assets.hide(id);
    }

    @GetMapping("/{id}/files/{filename}")
    public ResponseEntity<Resource> file(@PathVariable String id, @PathVariable String filename) throws IOException {
        PbrAssetStorage.FileEntry file = assets.file(id, filename);
        return ResponseEntity.ok().header("Cache-Control", IMMUTABLE).header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(file.mime())).body(new FileSystemResource(file.path()));
    }

    private static void add(Map<String, PbrUploadDTO.Texture> maps, String channel, MultipartFile file) throws IOException {
        if (file != null) {
            maps.put(channel, new PbrUploadDTO.Texture(file.getBytes(), file.getContentType()));
        }
    }
}

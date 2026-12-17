package com.zzzlew.domain.dto;

import java.util.List;
import java.util.Map;

public record PbrUploadDTO(String name, String materialName, String license, int baseRevision, String sourceType,
                           String sourceUri, double roughness, double metallic, List<Double> colorTint, double normalScale,
                           List<Double> uvScale, String materialClass, String tags, String recommendedRoles,
                           List<Double> realWorldSize, Map<String, Texture> textures) {
    public record Texture(byte[] data, String contentType) {
    }
}

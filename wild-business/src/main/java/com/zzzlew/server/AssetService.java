package com.zzzlew.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.zzzlew.domain.dto.PbrUploadDTO;
import com.zzzlew.storage.PbrAssetStorage;

import java.io.IOException;
import java.util.List;
import java.util.Map;

public interface AssetService {
    Map<String, Object> upload(PbrUploadDTO input) throws IOException;

    List<JsonNode> list() throws IOException;

    JsonNode get(String assetId) throws IOException;

    void hide(String assetId) throws IOException;

    PbrAssetStorage.FileEntry file(String assetId, String filename) throws IOException;
}

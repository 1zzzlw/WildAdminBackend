package com.zzzlew.server;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.Map;

public interface ItemCatalogService {
    Map<String, Object> list() throws IOException;

    JsonNode get(String id) throws IOException;

    Map<String, Object> importItem(String filename, byte[] data) throws IOException;

    Map<String, Object> delete(String id) throws IOException;
}

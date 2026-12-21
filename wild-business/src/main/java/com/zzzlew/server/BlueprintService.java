package com.zzzlew.server;

import com.baomidou.mybatisplus.spring.service.IService;
import com.fasterxml.jackson.databind.JsonNode;
import com.zzzlew.domain.entity.Blueprint;
import com.zzzlew.domain.vo.BlueprintSummaryVO;
import com.zzzlew.domain.vo.PageVO;
import com.zzzlew.security.ClientIdentity;

import java.util.List;
import java.util.Map;

public interface BlueprintService extends IService<Blueprint> {
    record Scene(String etag, byte[] body) {
    }

    List<BlueprintSummaryVO> scenes(ClientIdentity actor);

    Scene scene(String filename, ClientIdentity actor, List<String> validators);

    Map<String, Object> saveScene(String filename, ClientIdentity actor, JsonNode blueprint,
                                  String operationId, String label, Long baseRevision, Integer category);

    PageVO<Map<String, Object>> adminPage(ClientIdentity actor, String query, Boolean locked, Integer category,
                                         int page, int pageSize);

    int manage(ClientIdentity actor, List<String> filenames, boolean delete, Integer category);

    Map<String, Object> setLock(ClientIdentity actor, String filename, boolean locked);

    Map<String, Object> metrics(ClientIdentity actor, String filename);
}

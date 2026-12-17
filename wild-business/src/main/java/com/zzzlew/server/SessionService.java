package com.zzzlew.server;

import com.baomidou.mybatisplus.spring.service.IService;
import com.fasterxml.jackson.databind.JsonNode;
import com.zzzlew.domain.entity.ConversationSession;
import com.zzzlew.domain.vo.SessionSummaryVO;
import com.zzzlew.security.ClientIdentity;

import java.util.List;
import java.util.Map;

public interface SessionService extends IService<ConversationSession> {
    Object list(ClientIdentity actor, Integer limit, String cursor, String search, Integer category, String resume);

    Map<String, String> create(ClientIdentity actor);

    SessionSummaryVO get(String id, ClientIdentity actor);

    Map<String, String> update(String id, ClientIdentity actor, JsonNode body);

    Map<String, Object> delete(String id, ClientIdentity actor);

    List<JsonNode> messages(String id, ClientIdentity actor);

    Map<String, Object> appendMessages(String id, ClientIdentity actor, JsonNode body);

    List<JsonNode> turns(String id, ClientIdentity actor);

    Map<String, Object> replaceTurns(String id, ClientIdentity actor, JsonNode body);
}

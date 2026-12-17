package com.zzzlew.server;

import com.baomidou.mybatisplus.spring.service.IService;
import com.fasterxml.jackson.databind.JsonNode;
import com.zzzlew.domain.entity.AuditLog;
import com.zzzlew.domain.vo.PageVO;
import com.zzzlew.security.ClientIdentity;

import java.util.Map;

public interface AdminService extends IService<AuditLog> {
    Map<String, Object> statistics(ClientIdentity actor);

    PageVO<Map<String, Object>> users(ClientIdentity actor, String query, String status, int page, int pageSize);

    Map<String, Object> updateUser(ClientIdentity actor, String id, JsonNode body);

    Map<String, String> deleteUser(ClientIdentity actor, String id);

    PageVO<Map<String, Object>> logs(ClientIdentity actor, String userId, String action, String query,
                                     Long since, Long until, boolean details, int page, int pageSize);

    Map<String, Object> log(ClientIdentity actor, String id);

    int deleteLogs(ClientIdentity actor, String id);
}

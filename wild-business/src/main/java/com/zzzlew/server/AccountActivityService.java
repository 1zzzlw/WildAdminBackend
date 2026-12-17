package com.zzzlew.server;

import com.zzzlew.domain.entity.OperationReceipt;
import com.zzzlew.domain.entity.User;

import java.util.Map;

public interface AccountActivityService {
    User lockActive(String userId);

    Map<String, Object> usage(User user);

    void refreshQuota(User user);

    void chargeOperation(User user);

    OperationReceipt receipt(User actor, String key);

    void audit(User actor, String action, String resource, String sessionId, Map<String, ?> details);

    void audit(User actor, String action, String resource, String sessionId, Map<String, ?> details, String operationKey);

    long nextReset();
}

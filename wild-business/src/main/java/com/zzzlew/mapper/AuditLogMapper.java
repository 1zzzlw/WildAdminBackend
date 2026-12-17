package com.zzzlew.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zzzlew.domain.entity.AuditLog;

import java.util.List;
import java.util.Map;

public interface AuditLogMapper extends BaseMapper<AuditLog> {
    record Filter(String userId, String action, String query, Long since, Long until, boolean includeDetails,
                  long offset, int limit) {
    }

    List<AuditLog> page(Filter filter);

    long count(Filter filter);

    Map<String, Object> statistics(long weekAgo, long dayAgo);
}

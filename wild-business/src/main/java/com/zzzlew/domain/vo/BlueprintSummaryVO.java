package com.zzzlew.domain.vo;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.zzzlew.domain.entity.Blueprint;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record BlueprintSummaryVO(String filename, String sessionId, Integer categoryId, String name,
                                 int elementsCount, int componentsCount, boolean locked, Long lockedAt,
                                 long createdAt, long updatedAt) {
    public static BlueprintSummaryVO from(Blueprint row) {
        return new BlueprintSummaryVO(row.getFilename(), row.getSessionId(), row.getCategoryId(), row.getName(),
                row.getElementsCount(), row.getComponentsCount(), Boolean.TRUE.equals(row.getLocked()),
                row.getLockedAt(), row.getCreatedAt(), row.getUpdatedAt());
    }
}

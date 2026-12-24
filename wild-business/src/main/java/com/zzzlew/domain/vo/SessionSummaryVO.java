package com.zzzlew.domain.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record SessionSummaryVO(
        String sessionId, String filename, String name, String buildingType,
        @JsonInclude(JsonInclude.Include.NON_NULL) String author,
        @JsonInclude(JsonInclude.Include.NON_NULL) String style,
        @JsonInclude(JsonInclude.Include.NON_NULL) String blueprintType,
        Integer categoryId,
        long createdAt, long updatedAt, int elementsCount, int componentsCount,
        String status, boolean locked,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long messageCount,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long turnCount
) {
}

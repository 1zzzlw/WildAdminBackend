package com.zzzlew.domain.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record PageVO<T>(List<T> items, long total, int page, @JsonProperty("page_size") int pageSize) {
}

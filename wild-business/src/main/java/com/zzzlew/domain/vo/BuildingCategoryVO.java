package com.zzzlew.domain.vo;

import com.zzzlew.domain.entity.BuildingCategory;

public record BuildingCategoryVO(Integer id, String name) {
    public static BuildingCategoryVO from(BuildingCategory category) {
        return new BuildingCategoryVO(category.getId(), category.getName());
    }
}

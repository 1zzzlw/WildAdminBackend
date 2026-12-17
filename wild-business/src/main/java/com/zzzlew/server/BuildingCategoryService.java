package com.zzzlew.server;

import com.baomidou.mybatisplus.spring.service.IService;
import com.zzzlew.domain.entity.BuildingCategory;
import com.zzzlew.security.ClientIdentity;

import java.util.List;

public interface BuildingCategoryService extends IService<BuildingCategory> {
    List<BuildingCategory> categories();

    BuildingCategory saveCategory(Integer id, String name, ClientIdentity actor);

    void deleteCategory(int id, ClientIdentity actor);
}

package com.zzzlew.server.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.zzzlew.domain.entity.BuildingCategory;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.mapper.BuildingCategoryMapper;
import com.zzzlew.security.AccessControl;
import com.zzzlew.security.ClientIdentity;
import com.zzzlew.server.AccountActivityService;
import com.zzzlew.server.BuildingCategoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class BuildingCategoryServiceImpl extends ServiceImpl<BuildingCategoryMapper, BuildingCategory>
        implements BuildingCategoryService {
    private final AccountActivityService accounts;

    @Override
    public List<BuildingCategory> categories() {
        return list(Wrappers.<BuildingCategory>lambdaQuery().orderByAsc(BuildingCategory::getId));
    }

    @Override
    @Transactional
    public BuildingCategory saveCategory(Integer id, String input, ClientIdentity actor) {
        AccessControl.requireAdmin(actor);
        AccessControl.requireAdmin(accounts.lockActive(actor.userId()));
        String name = input.strip();
        if (name.isEmpty() || name.codePointCount(0, name.length()) > 48 || Set.of("全部", "未分类").contains(name)) {
            throw new BusinessException(400, "请输入有效标签名称，全部和未分类为系统选项");
        }
        BuildingCategory category = new BuildingCategory();
        category.setId(id);
        category.setName(name);
        try {
            if (id == null) {
                save(category);
            } else if (!updateById(category) && getById(id) == null) {
                throw new BusinessException(404, "建筑标签不存在");
            }
        } catch (DuplicateKeyException error) {
            throw new BusinessException(409, "已存在同名建筑标签");
        }
        return category;
    }

    @Override
    @Transactional
    public void deleteCategory(int id, ClientIdentity actor) {
        AccessControl.requireAdmin(actor);
        AccessControl.requireAdmin(accounts.lockActive(actor.userId()));
        try {
            if (!removeById(id)) {
                throw new BusinessException(404, "建筑标签不存在");
            }
        } catch (DataIntegrityViolationException error) {
            throw new BusinessException(409, "该标签仍有关联蓝图或会话，请先调整分类");
        }
    }
}

package com.zzzlew.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zzzlew.domain.entity.BuildingCategory;
import org.apache.ibatis.annotations.Select;

public interface BuildingCategoryMapper extends BaseMapper<BuildingCategory> {
    @Select("SELECT id FROM building_categories WHERE id = #{id} FOR SHARE")
    Integer lockExisting(int id);
}

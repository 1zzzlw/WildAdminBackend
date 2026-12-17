package com.zzzlew.controller;

import com.zzzlew.domain.vo.BuildingCategoryVO;
import com.zzzlew.security.ClientIdentity;
import com.zzzlew.server.BuildingCategoryService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class BuildingCategoryController {
    public record CategoryNameDTO(@NotBlank @Size(max = 48) String name) {
    }

    private final BuildingCategoryService categories;

    @GetMapping("/api/building-categories")
    public List<BuildingCategoryVO> list() {
        return categories.categories().stream().map(BuildingCategoryVO::from).toList();
    }

    @PostMapping("/api/admin/building-categories")
    public BuildingCategoryVO create(@RequestAttribute ClientIdentity actor, @Valid @RequestBody CategoryNameDTO input) {
        return BuildingCategoryVO.from(categories.saveCategory(null, input.name(), actor));
    }

    @PatchMapping("/api/admin/building-categories/{id}")
    public BuildingCategoryVO rename(@PathVariable @Min(1) int id, @RequestAttribute ClientIdentity actor,
                                   @Valid @RequestBody CategoryNameDTO input) {
        return BuildingCategoryVO.from(categories.saveCategory(id, input.name(), actor));
    }

    @DeleteMapping("/api/admin/building-categories/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable @Min(1) int id, @RequestAttribute ClientIdentity actor) {
        categories.deleteCategory(id, actor);
    }
}

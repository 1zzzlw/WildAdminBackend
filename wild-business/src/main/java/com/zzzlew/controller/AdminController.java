package com.zzzlew.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.zzzlew.domain.vo.PageVO;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.security.ClientIdentity;
import com.zzzlew.server.AdminService;
import com.zzzlew.server.BlueprintService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {
    private static final String METRICS_SUFFIX = "/metrics";

    public record BlueprintBatchDTO(@NotNull @Size(min = 1, max = 100) List<@NotBlank String> filenames) {
    }

    public record BlueprintLockDTO(@NotNull Boolean locked) {
    }

    private final AdminService admin;
    private final BlueprintService blueprints;

    @GetMapping("/stats")
    public Map<String, Object> statistics(@RequestAttribute ClientIdentity actor) {
        return admin.statistics(actor);
    }

    @GetMapping("/users")
    public PageVO<Map<String, Object>> users(@RequestAttribute ClientIdentity actor,
                                             @RequestParam(defaultValue = "") @Size(max = 128) String query,
                                             @RequestParam(required = false) String status,
                                             @RequestParam(defaultValue = "1") @Min(1) int page,
                                             @RequestParam(name = "page_size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return admin.users(actor, query, status, page, size);
    }

    @PatchMapping("/users/{id}")
    public Map<String, Object> updateUser(@RequestAttribute ClientIdentity actor, @PathVariable String id,
                                          @RequestBody JsonNode body) {
        return admin.updateUser(actor, id, body);
    }

    @DeleteMapping("/users/{id}")
    public Map<String, String> deleteUser(@RequestAttribute ClientIdentity actor, @PathVariable String id) {
        return admin.deleteUser(actor, id);
    }

    @GetMapping("/logs")
    public PageVO<Map<String, Object>> logs(@RequestAttribute ClientIdentity actor,
                                            @RequestParam(name = "user_id", required = false) @Size(max = 36) String userId,
                                            @RequestParam(required = false) @Size(max = 64) String action,
                                            @RequestParam(defaultValue = "") @Size(max = 128) String query,
                                            @RequestParam(required = false) @Min(0) Long since,
                                            @RequestParam(required = false) @Min(0) Long until,
                                            @RequestParam(name = "include_details", defaultValue = "true") boolean details,
                                            @RequestParam(defaultValue = "1") @Min(1) int page,
                                            @RequestParam(name = "page_size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return admin.logs(actor, userId, action, query, since, until, details, page, size);
    }

    @GetMapping("/logs/{id}")
    public Map<String, Object> log(@RequestAttribute ClientIdentity actor, @PathVariable @Size(max = 64) String id) {
        return admin.log(actor, id);
    }

    @DeleteMapping("/logs/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteLog(@RequestAttribute ClientIdentity actor, @PathVariable @Size(max = 64) String id) {
        admin.deleteLogs(actor, id);
    }

    @DeleteMapping("/logs")
    public Map<String, Integer> clearLogs(@RequestAttribute ClientIdentity actor) {
        return Map.of("deleted", admin.deleteLogs(actor, null));
    }

    @GetMapping("/blueprints")
    public PageVO<Map<String, Object>> blueprints(@RequestAttribute ClientIdentity actor,
                                                  @RequestParam(defaultValue = "") @Size(max = 128) String query,
                                                  @RequestParam(required = false) Boolean locked,
                                                  @RequestParam(name = "category_id", required = false) @Min(0) Integer category,
                                                  @RequestParam(defaultValue = "1") @Min(1) int page,
                                                  @RequestParam(name = "page_size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return blueprints.adminPage(actor, query, locked, category, page, size);
    }

    @PostMapping("/blueprints/classify")
    public Map<String, Integer> classify(@RequestAttribute ClientIdentity actor, @RequestBody JsonNode body) {
        JsonNode category = body.path("category_id");
        JsonNode filenames = body.path("filenames");
        if (!filenames.isArray() || (!category.isNull()
                && (!category.isIntegralNumber() || !category.canConvertToInt() || category.intValue() < 1))) {
            throw new BusinessException(422, "分类参数无效");
        }
        java.util.ArrayList<String> names = new java.util.ArrayList<>();
        for (JsonNode filename : filenames) {
            if (!filename.isTextual()) {
                throw new BusinessException(422, "蓝图名称必须是文本");
            }
            names.add(filename.asText());
        }
        Integer id = category.isNull() ? null : category.intValue();
        return Map.of("updated", blueprints.manage(actor, names, false, id));
    }

    @PostMapping("/blueprints/delete")
    public Map<String, Integer> deleteBlueprints(@RequestAttribute ClientIdentity actor, @Valid @RequestBody BlueprintBatchDTO body) {
        return Map.of("deleted", blueprints.manage(actor, body.filenames(), true, null));
    }

    @GetMapping("/blueprints/{*filename}")
    public Map<String, Object> metrics(@RequestAttribute ClientIdentity actor, @PathVariable String filename) {
        if (!filename.endsWith(METRICS_SUFFIX)) {
            throw new BusinessException(404, "找不到蓝图统计路径");
        }
        String name = BlueprintController.relative(filename.substring(0, filename.length() - METRICS_SUFFIX.length()));
        return blueprints.metrics(actor, name);
    }

    @PatchMapping("/blueprints/{*filename}")
    public Map<String, Object> setLock(@RequestAttribute ClientIdentity actor, @PathVariable String filename,
                                       @Valid @RequestBody BlueprintLockDTO body) {
        return blueprints.setLock(actor, BlueprintController.relative(filename), body.locked());
    }
}

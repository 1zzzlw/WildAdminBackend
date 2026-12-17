package com.zzzlew.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.zzzlew.domain.vo.SessionSummaryVO;
import com.zzzlew.security.ClientIdentity;
import com.zzzlew.server.SessionService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/sessions")
@RequiredArgsConstructor
public class SessionController {
    private final SessionService sessions;

    @GetMapping
    public ResponseEntity<Object> list(@RequestAttribute ClientIdentity actor,
                                       @RequestParam(required = false) @Min(1) @Max(100) Integer limit,
                                       @RequestParam(required = false) @Size(max = 148) String cursor,
                                       @RequestParam(defaultValue = "") @Size(max = 255) String search,
                                       @RequestParam(name = "category_id", required = false) @Min(0) Integer category,
                                       @RequestParam(required = false) @Size(max = 128) String resume) {
        return ResponseEntity.ok().header("Cache-Control", "no-store, max-age=0")
                .body(sessions.list(actor, limit, cursor, search, category, resume));
    }

    @PostMapping
    public Map<String, String> create(@RequestAttribute ClientIdentity actor) {
        return sessions.create(actor);
    }

    @GetMapping("/{id}")
    public SessionSummaryVO get(@PathVariable String id, @RequestAttribute ClientIdentity actor) {
        return sessions.get(id, actor);
    }

    @PutMapping("/{id}")
    public Map<String, String> update(@PathVariable String id, @RequestAttribute ClientIdentity actor,
                                      @RequestBody JsonNode body) {
        return sessions.update(id, actor, body);
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable String id, @RequestAttribute ClientIdentity actor) {
        return sessions.delete(id, actor);
    }

    @GetMapping("/{id}/messages")
    public List<JsonNode> messages(@PathVariable String id, @RequestAttribute ClientIdentity actor) {
        return sessions.messages(id, actor);
    }

    @PostMapping("/{id}/messages")
    public Map<String, Object> appendMessages(@PathVariable String id, @RequestAttribute ClientIdentity actor,
                                              @RequestBody JsonNode body) {
        return sessions.appendMessages(id, actor, body);
    }

    @GetMapping("/{id}/turns")
    public List<JsonNode> turns(@PathVariable String id, @RequestAttribute ClientIdentity actor) {
        return sessions.turns(id, actor);
    }

    @PutMapping("/{id}/turns")
    public Map<String, Object> replaceTurns(@PathVariable String id, @RequestAttribute ClientIdentity actor,
                                            @RequestBody JsonNode body) {
        return sessions.replaceTurns(id, actor, body);
    }
}

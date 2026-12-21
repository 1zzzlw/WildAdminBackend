package com.zzzlew.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.zzzlew.domain.vo.BlueprintSummaryVO;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.security.ClientIdentity;
import com.zzzlew.server.BlueprintService;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.UriUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

@RestController
@RequestMapping("/api/scenes")
@RequiredArgsConstructor
public class BlueprintController {
    private final BlueprintService blueprints;

    @GetMapping
    public ResponseEntity<List<BlueprintSummaryVO>> list(@RequestAttribute ClientIdentity actor) {
        return noCache().body(blueprints.scenes(actor));
    }

    @GetMapping("/{*filename}")
    public ResponseEntity<byte[]> get(@PathVariable String filename, @RequestAttribute ClientIdentity actor,
                                      @RequestHeader(value = "If-None-Match", defaultValue = "") String condition,
                                      @RequestHeader(value = "Accept-Encoding", defaultValue = "") String encoding)
            throws IOException {
        List<String> validators = Arrays.stream(condition.split(",")).map(String::strip)
                .filter(value -> !value.isEmpty())
                .map(value -> value.startsWith("W/\"") ? value.substring(2) : value)
                .toList();
        long begin = System.nanoTime();
        BlueprintService.Scene scene = blueprints.scene(relative(filename), actor, validators);
        byte[] body = scene.body();
        String timing = String.format(Locale.ROOT, "wild-db;dur=%.2f", (System.nanoTime() - begin) / 1_000_000.0);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(body == null ? 304 : 200)
                .header(HttpHeaders.CACHE_CONTROL, "private, no-cache").eTag("W/" + scene.etag())
                .header(HttpHeaders.VARY, HttpHeaders.ACCEPT_ENCODING);
        if (body == null) {
            return response.header("Server-Timing", timing).build();
        }
        if (body.length >= 4096 && acceptsGzip(encoding)) {
            long gzipStart = System.nanoTime();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (GZIPOutputStream stream = new GZIPOutputStream(bytes)) {
                stream.write(body);
            }
            timing += String.format(Locale.ROOT, ", wild-gzip;dur=%.2f", (System.nanoTime() - gzipStart) / 1_000_000.0);
            if (bytes.size() < body.length) {
                body = bytes.toByteArray();
                response.header(HttpHeaders.CONTENT_ENCODING, "gzip");
            }
        }
        return response.header("Server-Timing", timing).contentType(MediaType.APPLICATION_JSON).body(body);
    }

    @PutMapping("/{*filename}")
    public Map<String, Object> save(@PathVariable String filename, @RequestAttribute ClientIdentity actor,
                                    @RequestBody JsonNode blueprint,
                                    @RequestHeader(value = "X-Operation-Id", required = false)
                                    @Size(max = 128) @Pattern(regexp = "[A-Za-z0-9_-]+") String operationId,
                                    @RequestHeader(value = "X-Operation-Label", defaultValue = "")
                                    @Size(max = 2400) String label,
                                    @RequestHeader(value = "X-Base-Revision", required = false)
                                    @Min(0) Long revision,
                                    @RequestHeader(value = "X-Building-Category", required = false)
                                    @Min(0) Integer category) {
        String decoded;
        try {
            decoded = UriUtils.decode(label, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException error) {
            throw new BusinessException(400, "操作名称编码无效");
        }
        if (decoded.isEmpty()) {
            decoded = "保存蓝图";
        }
        int length = Math.min(200, decoded.codePointCount(0, decoded.length()));
        return blueprints.saveScene(relative(filename), actor, blueprint, operationId,
                decoded.substring(0, decoded.offsetByCodePoints(0, length)), revision, category);
    }

    @DeleteMapping("/{*filename}")
    public Map<String, String> delete(@PathVariable String filename, @RequestAttribute ClientIdentity actor) {
        String relative = relative(filename);
        blueprints.manage(actor, List.of(relative), true, null);
        return Map.of("status", "deleted", "filename", relative);
    }

    static String relative(String value) {
        return value.startsWith("/") ? value.substring(1) : value;
    }

    private static ResponseEntity.BodyBuilder noCache() {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store, max-age=0");
    }

    private static boolean acceptsGzip(String header) {
        Map<String, Double> weights = new HashMap<>();
        for (String entry : header.toLowerCase(Locale.ROOT).split(",")) {
            String[] options = entry.strip().split(";", 2);
            String name = options[0].strip();
            if (!name.equals("gzip") && !name.equals("*")) {
                continue;
            }
            double weight = 1;
            if (options.length == 2 && options[1].strip().startsWith("q=")) {
                try {
                    weight = Double.parseDouble(options[1].strip().substring(2));
                } catch (NumberFormatException error) {
                    weight = 0;
                }
            }
            weights.put(name, weight);
        }
        double weight = weights.getOrDefault("gzip", weights.getOrDefault("*", 0.0));
        return weight > 0 && weight <= 1;
    }
}

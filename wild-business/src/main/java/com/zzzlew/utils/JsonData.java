package com.zzzlew.utils;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

@Component
@RequiredArgsConstructor
public class JsonData {
    private final ObjectMapper mapper;

    public ObjectNode object() {
        return mapper.createObjectNode();
    }

    public JsonNode read(String value) {
        try {
            return mapper.readTree(value);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("存储中的 JSON 无法解析", error);
        }
    }

    public String write(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("JSON 写入失败", error);
        }
    }

    public String fingerprint(JsonNode value) {
        return sha256(canonical(value));
    }

    public String canonical(JsonNode value) {
        StringBuilder result = new StringBuilder();
        append(value, result);
        return result.toString();
    }

    // 保持旧 Python 收据和 PBR 资产使用的排序、紧凑 JSON 与常用浮点格式。
    private void append(JsonNode value, StringBuilder result) {
        if (value.isObject()) {
            List<String> keys = new ArrayList<>();
            value.fieldNames().forEachRemaining(keys::add);
            keys.sort(JsonData::compareCodePoints);
            result.append('{');
            for (int i = 0; i < keys.size(); i++) {
                if (i > 0) {
                    result.append(',');
                }
                String key = keys.get(i);
                result.append(write(key)).append(':');
                append(value.get(key), result);
            }
            result.append('}');
        } else if (value.isArray()) {
            result.append('[');
            for (int i = 0; i < value.size(); i++) {
                if (i > 0) {
                    result.append(',');
                }
                append(value.get(i), result);
            }
            result.append(']');
        } else if (value.isFloatingPointNumber()) {
            result.append(decimal(value.doubleValue()));
        } else {
            result.append(write(value));
        }
    }

    private static int compareCodePoints(String left, String right) {
        int i = 0;
        int j = 0;
        while (i < left.length() && j < right.length()) {
            int a = left.codePointAt(i);
            int b = right.codePointAt(j);
            if (a != b) {
                return Integer.compare(a, b);
            }
            i += Character.charCount(a);
            j += Character.charCount(b);
        }
        return Integer.compare(left.length() - i, right.length() - j);
    }

    private static String decimal(double value) {
        if (!Double.isFinite(value)) {
            throw new com.zzzlew.exception.BusinessException(422, "数值必须有限");
        }
        if (value == 0) {
            return Double.toString(value);
        }
        BigDecimal number = BigDecimal.valueOf(value).stripTrailingZeros();
        int exponent = number.precision() - number.scale() - 1;
        if (exponent >= -4 && exponent < 16) {
            String plain = number.toPlainString();
            return number.scale() > 0 ? plain : plain + ".0";
        }
        String mantissa = number.movePointLeft(exponent).stripTrailingZeros().toPlainString();
        return mantissa + "e" + (exponent < 0 ? "-" : "+")
                + (Math.abs(exponent) < 10 ? "0" : "") + Math.abs(exponent);
    }

    public static String sha256(String value) {
        return sha256(value.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}

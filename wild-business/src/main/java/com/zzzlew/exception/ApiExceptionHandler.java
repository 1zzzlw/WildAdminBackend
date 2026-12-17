package com.zzzlew.exception;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestValueException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@Slf4j
@RestControllerAdvice
public class ApiExceptionHandler {
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Map<String, Object>> business(BusinessException error) {
        return response(error.status(), error.detail());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> invalidBody(MethodArgumentNotValidException error) {
        return response(422, error.getBindingResult().getFieldErrors().stream()
                .map(field -> Map.of("loc", List.of("body", field.getField()),
                        "msg", String.valueOf(field.getDefaultMessage()), "type", "value_error"))
                .toList());
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingRequestValueException.class, MissingServletRequestPartException.class,
            HandlerMethodValidationException.class})
    public ResponseEntity<Map<String, Object>> invalidInput(Exception error) {
        return response(422, "请求参数格式不正确");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> uploadLimit(MaxUploadSizeExceededException error) {
        return response(413, "上传文件超过大小限制");
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<Map<String, Object>> conflict(DuplicateKeyException error) {
        return response(409, "该记录已存在，请刷新后重试");
    }

    @ExceptionHandler({DataAccessException.class, IOException.class})
    public ResponseEntity<Map<String, Object>> unavailable(Exception error) {
        log.warn("业务存储异常，类型为 {}", error.getClass().getSimpleName());
        return response(503, "数据服务暂不可用，请稍后重试");
    }

    private ResponseEntity<Map<String, Object>> response(int status, Object detail) {
        return ResponseEntity.status(status).body(Map.of("detail", detail));
    }
}

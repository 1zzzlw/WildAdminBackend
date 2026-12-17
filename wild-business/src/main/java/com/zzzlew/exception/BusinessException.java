package com.zzzlew.exception;

public class BusinessException extends RuntimeException {
    private final int status;
    private final Object detail;

    public BusinessException(int status, Object detail) {
        super(String.valueOf(detail));
        this.status = status;
        this.detail = detail;
    }

    public int status() {
        return status;
    }

    public Object detail() {
        return detail;
    }
}

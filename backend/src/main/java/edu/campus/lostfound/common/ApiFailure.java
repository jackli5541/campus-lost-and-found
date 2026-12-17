package edu.campus.lostfound.common;

import java.util.Map;

public class ApiFailure extends RuntimeException {
    private final int status;
    private final String code;
    private final Long retryAfter;
    private final Map<String, String> details;

    public ApiFailure(int status, String code, String message) {
        this(status, code, message, null);
    }

    public ApiFailure(int status, String code, String message, Long retryAfter) {
        this(status, code, message, retryAfter, null);
    }

    public ApiFailure(int status, String code, String message, Long retryAfter, Map<String, String> details) {
        super(message);
        this.status = status;
        this.code = code;
        this.retryAfter = retryAfter;
        this.details = details;
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    public Long retryAfter() {
        return retryAfter;
    }

    public Map<String, String> details() {
        return details;
    }

    public static ApiFailure validation(String message) {
        return new ApiFailure(422, "VALIDATION_FAILED", message);
    }

    public static ApiFailure authRequired() {
        return new ApiFailure(401, "AUTH_REQUIRED", "请先登录");
    }
}

package edu.campus.lostfound.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.TypeMismatchException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import java.util.Map;

@RestControllerAdvice
public class ApiResponses {
    public static final String REQUEST_ID = "requestId";
    static final String RESULT_CODE = ApiResponses.class.getName() + ".resultCode";

    public record Success<T>(T data, String requestId) {}
    public record ErrorBody(String code, String message, @JsonInclude(JsonInclude.Include.NON_NULL)
                            Map<String, String> details) {}
    public record Failure(ErrorBody error, String requestId) {}

    public static <T> Success<T> success(HttpServletRequest request, T data) {
        return new Success<>(data, requestId(request));
    }

    public static Failure failure(HttpServletRequest request, ApiFailure error) {
        request.setAttribute(RESULT_CODE, error.code());
        return new Failure(new ErrorBody(error.code(), error.getMessage(), error.details()), requestId(request));
    }

    @ExceptionHandler(ApiFailure.class)
    ResponseEntity<Failure> onFailure(HttpServletRequest request, HttpServletResponse response, ApiFailure error) {
        if (error.retryAfter() != null) {
            response.setHeader(HttpHeaders.RETRY_AFTER, error.retryAfter().toString());
        }
        return ResponseEntity.status(error.status()).body(failure(request, error));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Failure> onDatabaseFailure(HttpServletRequest request) {
        var error = new ApiFailure(503, "SERVICE_UNAVAILABLE", "服务暂时不可用，请稍后重试");
        return ResponseEntity.status(error.status()).body(failure(request, error));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Failure> onUnexpectedFailure(HttpServletRequest request, Exception exception) {
        int status = switch (exception) {
            case MaxUploadSizeExceededException ignored -> 413;
            case MultipartException ignored -> 400;
            case TypeMismatchException ignored -> 400;
            case HttpMessageNotReadableException ignored -> 400;
            case ErrorResponse error -> error.getStatusCode().value();
            default -> 500;
        };
        var failure = switch (status) {
            case 400 -> new ApiFailure(status, "BAD_REQUEST", "请求格式有误");
            case 404 -> new ApiFailure(status, "NOT_FOUND", "接口不存在");
            case 405 -> new ApiFailure(status, "METHOD_NOT_ALLOWED", "请求方法不可用");
            case 413 -> new ApiFailure(status, "MEDIA_TOO_LARGE", "图片大小不能超过 5 MB");
            case 415 -> new ApiFailure(status, "MEDIA_TYPE_INVALID", "请求格式不受支持");
            default -> new ApiFailure(status, "REQUEST_FAILED", "请求未能完成，请稍后重试");
        };
        return ResponseEntity.status(status).body(failure(request, failure));
    }

    private static String requestId(HttpServletRequest request) {
        return (String) request.getAttribute(REQUEST_ID);
    }
}

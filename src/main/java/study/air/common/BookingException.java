package study.air.common;

import org.springframework.http.HttpStatus;

/** 업무 규칙 때문에 처리할 수 없는 요청. code는 화면과 시험에서 구분하는 이름이다. */
public class BookingException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    private BookingException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static BookingException invalid(String code, String message) {
        return new BookingException(HttpStatus.BAD_REQUEST, code, message);
    }

    public static BookingException notFound(String code, String message) {
        return new BookingException(HttpStatus.NOT_FOUND, code, message);
    }

    public static BookingException conflict(String code, String message) {
        return new BookingException(HttpStatus.CONFLICT, code, message);
    }

    public static BookingException unavailable(String code, String message) {
        return new BookingException(HttpStatus.SERVICE_UNAVAILABLE, code, message);
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}

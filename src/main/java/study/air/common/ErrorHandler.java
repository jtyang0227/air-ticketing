package study.air.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ProblemDetail;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ErrorHandler extends ResponseEntityExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ErrorHandler.class);

    @ExceptionHandler
    ProblemDetail handle(BookingException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(e.status(), e.getMessage());
        problem.setProperty("code", e.code());
        return problem;
    }

    /**
     * 기다리면 풀릴 일이면 503으로 알려 다시 눌러 보게 하고, 나머지는 우리 잘못이라 500이다.
     * 커밋하는 순간에 끊기면 일이 끝났는지 알 수 없으므로 실패했다고 쓰지 않는다. 같은 키로 다시 누르면 이미 끝난 일은 그 결과를 받는다.
     */
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ProblemDetail database(RuntimeException e) {
        if (!Trouble.passing(e)) {
            throw e;
        }
        log.warn("데이터베이스를 기다리다 물러났습니다: {}", e.getMessage());
        return handle(BookingException.unavailable("BUSY", "지금은 답하기 어렵습니다. 잠시 뒤에 다시 눌러 주세요."));
    }
}

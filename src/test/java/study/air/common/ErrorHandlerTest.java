package study.air.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTimeoutException;
import java.sql.SQLTransientConnectionException;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.TransactionTimedOutException;

class ErrorHandlerTest {
    private final ErrorHandler handler = new ErrorHandler();

    @Test
    void 기다리면_풀릴_일만_다시_눌러_보라고_하고_우리_잘못은_숨기지_않는다() {
        for (RuntimeException e : List.of(
                new CannotAcquireLockException("잠긴 줄", new SQLException("ORA-30006")),
                new CannotCreateTransactionException("쉬는 연결 없음", new SQLTransientConnectionException()),
                new TransactionTimedOutException("시간 넘김"),
                new QueryTimeoutException("느린 쿼리", new SQLTimeoutException("ORA-01013")),
                new DataAccessResourceFailureException("끊긴 연결", new SQLRecoverableException("ORA-03113")),
                new TransactionSystemException("끊긴 연결로 되돌리기", new SQLException("Connection is closed")))) {
            assertThat(handler.database(e).getStatus()).as(e.getMessage()).isEqualTo(503);
        }
        var ours = new DataIntegrityViolationException("좌석이 음수", new SQLException("ORA-02290"));
        assertThatThrownBy(() -> handler.database(ours)).isSameAs(ours);
    }
}

package study.air.common;

import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;

import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.TransactionTimedOutException;

/** 데이터베이스가 낸 오류가 기다리면 풀릴 일인지 가린다. 우리가 잘못 쓴 문장이나 제약에 걸린 것은 기다려도 그대로다. */
public final class Trouble {
    private Trouble() {
    }

    public static boolean passing(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof PessimisticLockingFailureException     // 누가 잠근 줄을 5초 동안 기다렸다
                    || t instanceof TransactionTimedOutException    // 트랜잭션이 정한 시간을 넘겼다
                    || t instanceof SQLTransientException           // 쉬는 연결이 없거나 쿼리가 정한 시간을 넘겼다
                    || t instanceof SQLRecoverableException         // 연결이 끊겼다
                    || t instanceof TransactionSystemException) {   // 끊긴 연결로 커밋하거나 되돌리려 했다
                return true;
            }
        }
        return false;
    }
}

package study.air.watch;

import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.springframework.stereotype.Component;

/** MyBatis가 SQL 하나를 보내고 답을 다 읽을 때까지 걸린 시간을 잰다. 연습용 결제 회사와 문자 회사는 바깥에 있는 셈이므로 그들의 SQL은 세지 않는다. */
@Component
@Intercepts({
        @Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class}),
        @Signature(type = Executor.class, method = "query", args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class})})
class SqlTimer implements Interceptor {
    private final Watch watch;

    SqlTimer(Watch watch) {
        this.watch = watch;
    }

    @Override
    public Object intercept(Invocation call) throws Throwable {
        String id = ((MappedStatement) call.getArgs()[0]).getId();
        if (id.startsWith("study.air.practice.")) {
            return call.proceed();
        }
        long began = System.nanoTime();
        try {
            return call.proceed();
        } finally {
            watch.ran(id, System.nanoTime() - began);
        }
    }
}

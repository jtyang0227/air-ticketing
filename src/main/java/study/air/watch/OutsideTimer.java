package study.air.watch;

import java.util.Arrays;
import java.util.Objects;
import java.util.stream.Stream;

import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;

import study.air.common.Outside;

/** 바깥 회사를 부르는 앞뒤에 끼워 답을 기다린 시간을 잰다. 부르는 쪽 코드는 재는 일을 모른다. */
@Component
class OutsideTimer implements BeanPostProcessor {
    private final ObjectProvider<Watch> watch;   // 다른 빈보다 먼저 만들어지므로 쓸 때 찾는다

    OutsideTimer(ObjectProvider<Watch> watch) {
        this.watch = watch;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String name) {
        Outside company = Stream.concat(Stream.of(bean.getClass()), Arrays.stream(ClassUtils.getAllInterfaces(bean))).map(type -> type.getAnnotation(Outside.class))
                .filter(Objects::nonNull).findFirst().orElse(null);
        if (company == null) {
            return bean;
        }
        ProxyFactory proxy = new ProxyFactory(bean);
        proxy.addAdvice((MethodInterceptor) call -> time(company, call));
        return proxy.getProxy(bean.getClass().getClassLoader());
    }

    private Object time(Outside company, MethodInvocation call) throws Throwable {
        long began = System.nanoTime();
        boolean answered = false;
        try {
            Object answer = call.proceed();
            answered = true;
            return answer;
        } catch (Exception e) {
            answered = Arrays.stream(company.answers()).anyMatch(type -> type.isInstance(e));
            throw e;
        } finally {
            watch.getObject().waited(company.value(), System.nanoTime() - began, answered);
        }
    }
}

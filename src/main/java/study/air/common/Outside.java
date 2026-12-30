package study.air.common;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 바깥 회사를 부르는 곳에 붙인다. 답을 기다린 시간을 우리 서버가 쓴 시간과 따로 잰다(watch 꾸러미). */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface Outside {
    /** 회사 이름. */
    String value();

    /** 예외이지만 답은 받은 것. 카드사의 거절이 그렇다. */
    Class<? extends Exception>[] answers() default {};
}

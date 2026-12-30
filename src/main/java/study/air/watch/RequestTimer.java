package study.air.watch;

import java.io.IOException;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** 우리 서버가 답하는 데 쓴 시간을 잰다. 바깥 회사를 기다린 시간은 빼고, 매진처럼 규칙에 따라 거절한 답(4xx)은 실패로 세지 않는다. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RequestTimer extends OncePerRequestFilter {
    private final Watch watch;

    RequestTimer(Watch watch) {
        this.watch = watch;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        Kind kind = Kind.of(request.getMethod(), request.getRequestURI());
        if (kind == null) {
            chain.doFilter(request, response);
            return;
        }
        long began = System.nanoTime(), away = Watch.away();
        boolean answered = false;
        try {
            chain.doFilter(request, response);
            answered = true;
        } finally {
            watch.answered(kind, System.nanoTime() - began - (Watch.away() - away), !answered || response.getStatus() >= 500);
        }
    }
}

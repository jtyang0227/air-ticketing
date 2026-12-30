package study.air.staff;

import static org.springframework.http.HttpMethod.GET;
import static study.air.staff.Duty.COUNSEL;
import static study.air.staff.Duty.FLIGHT;
import static study.air.staff.Duty.MONEY;
import static study.air.staff.Duty.PRIVACY;
import static study.air.staff.Duty.SALES;
import static study.air.staff.Duty.SYSTEM;

import java.io.IOException;
import java.util.Arrays;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.CsrfConfigurer;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;

import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/**
 * 직원 화면이 부르는 주소를 로그인한 직원에게, 맡은 일만큼만 연다. 손님이 부르는 주소는 이 검사를 지나지 않는다.
 * 직원 주소인데 아래에 적지 않은 것은 아무도 부를 수 없다. 새 주소를 만들고 적기를 잊었을 때, 열려 있는 것보다 닫혀 있는 것이 낫다.
 */
@Configuration
class StaffSecurity {
    private static final String[] STAFF = {"/api/staff/**", "/api/desk/**", "/api/operations/**", "/api/gates/**", "/api/settlements/**", "/api/work/**", "/api/agent/memory/**"};

    private final JsonMapper json;

    StaffSecurity(JsonMapper json) {
        this.json = json;
    }

    @Bean
    SecurityFilterChain staffOnly(HttpSecurity http) throws Exception {
        return http.securityMatcher(STAFF)
                .authorizeHttpRequests(open -> open
                        .requestMatchers("/api/staff/me").authenticated()
                        .requestMatchers("/api/desk/pnrs/**", "/api/work/**").access(only(COUNSEL))
                        .requestMatchers(GET, "/api/operations/*", "/api/desk/flights/*").access(only(FLIGHT, SALES))
                        .requestMatchers("/api/operations/**", "/api/desk/flights/*/passengers", "/api/gates/**").access(only(FLIGHT))
                        .requestMatchers("/api/desk/flights/**", "/api/desk/sales/**", "/api/desk/news/**").access(only(SALES))
                        .requestMatchers("/api/settlements/**").access(only(MONEY))
                        .requestMatchers("/api/desk/watch", "/api/agent/memory/**").access(only(SYSTEM))
                        .requestMatchers("/api/staff/privacy").access(only(PRIVACY))
                        .anyRequest().denyAll())
                .formLogin(form -> form.loginPage("/desk-login.html").loginProcessingUrl("/api/staff/login").usernameParameter("loginId")
                        .successHandler((request, response, who) -> response.setStatus(HttpStatus.NO_CONTENT.value()))
                        .failureHandler((request, response, e) -> refuse(response, HttpStatus.UNAUTHORIZED, "LOGIN_FAILED", e.getMessage())))
                .logout(out -> out.logoutUrl("/api/staff/logout").logoutSuccessHandler((request, response, who) -> response.setStatus(HttpStatus.NO_CONTENT.value())))
                .csrf(CsrfConfigurer::spa)   // 다른 사이트가 직원의 브라우저를 시켜 보낸 요청을 막는다. 화면은 쿠키로 받은 표를 머리글에 옮겨 적는다(common.js)
                .exceptionHandling(no -> no
                        .authenticationEntryPoint((request, response, e) -> refuse(response, HttpStatus.UNAUTHORIZED, "LOGIN", "직원 로그인이 필요합니다."))
                        .accessDeniedHandler((request, response, e) -> {
                            if (e instanceof CsrfException) {
                                refuse(response, HttpStatus.FORBIDDEN, "OLD_PAGE", "화면을 연 지 오래돼 처리하지 못했습니다. 새로 고친 다음 다시 눌러 주세요.");
                            } else {
                                refuse(response, HttpStatus.FORBIDDEN, "NOT_MY_DUTY", "맡은 일이 아니어서 열 수 없습니다.");
                            }
                        }))
                .requestCache(cache -> cache.disable())
                .build();
    }

    private static AuthorizationManager<RequestAuthorizationContext> only(Duty... duties) {
        return AuthorityAuthorizationManager.hasAnyAuthority(Arrays.stream(duties).map(Duty::name).toArray(String[]::new));
    }

    /** 로그인을 이어 주는 쿠키. 서버 설정에 맡기면 jar로 띄울 때와 WAR로 올릴 때 붙는 속성이 달라서 여기에 적는다. */
    @Bean
    CookieSerializer staffCookie() {
        DefaultCookieSerializer cookie = new DefaultCookieSerializer();
        cookie.setCookieName("ZXSTAFF");
        cookie.setUseHttpOnlyCookie(true);   // 화면의 스크립트가 읽지 못한다
        cookie.setSameSite("Strict");        // 다른 사이트에서 시작한 요청에는 실리지 않는다
        return cookie;
    }

    @Bean
    PasswordEncoder passwords() {
        return new BCryptPasswordEncoder();
    }

    /** 다른 오류와 같은 꼴로 답한다(ErrorHandler). */
    private void refuse(HttpServletResponse response, HttpStatus status, String code, String why) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, why);
        problem.setProperty("code", code);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        json.writeValue(response.getOutputStream(), problem);
    }
}

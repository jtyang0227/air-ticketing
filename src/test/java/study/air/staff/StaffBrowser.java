package study.air.staff;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import jakarta.servlet.http.Cookie;

/** 직원의 브라우저 하나. 받은 쿠키를 다음 요청에 보내고, 화면(common.js)처럼 표를 쿠키에서 머리글로 옮겨 적는다. */
class StaffBrowser {
    private final MockMvc mvc;
    private final String ip;
    final Map<String, Cookie> cookies = new LinkedHashMap<>();

    StaffBrowser(MockMvc mvc, String ip) {
        this.mvc = mvc;
        this.ip = ip;
    }

    ResultActions send(MockHttpServletRequestBuilder request) throws Exception {
        Cookie token = cookies.get("XSRF-TOKEN");
        return sendAs(token == null ? request : request.header("X-XSRF-TOKEN", token.getValue()));
    }

    /** 표를 옮겨 적지 않는다. 다른 사이트가 이 브라우저를 시켜 보낸 요청은 이렇게 온다. */
    ResultActions sendAs(MockHttpServletRequestBuilder request) throws Exception {
        if (!cookies.isEmpty()) {
            request.cookie(cookies.values().toArray(Cookie[]::new));
        }
        ResultActions result = mvc.perform(request.with(r -> {
            r.setRemoteAddr(ip);
            return r;
        }));
        for (Cookie cookie : result.andReturn().getResponse().getCookies()) {
            if (cookie.getMaxAge() == 0) {
                cookies.remove(cookie.getName());
            } else {
                cookies.put(cookie.getName(), cookie);
            }
        }
        return result;
    }

    ResultActions enter(String loginId, String password) throws Exception {
        send(get("/api/staff/me"));   // 표를 받는다
        ResultActions entered = send(post("/api/staff/login").param("loginId", loginId).param("password", password));
        send(get("/api/staff/me"));   // 들어오면 표가 바뀐다
        return entered;
    }
}

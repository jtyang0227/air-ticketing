package study.air.staff;

import java.time.LocalDate;
import java.util.Set;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 들어오고 나가는 주소(/login, /logout)는 StaffSecurity가 받는다. */
@RestController
@RequestMapping("/api/staff")
class StaffController {
    record Me(String loginId, String name, Set<Duty> duties) {
    }

    private final PrivacyLog log;

    StaffController(PrivacyLog log) {
        this.log = log;
    }

    @GetMapping("/me")
    Me me(@AuthenticationPrincipal Staff staff) {
        return new Me(staff.loginId(), staff.name(), staff.duties());
    }

    /** 하루의 접속기록을 늦은 것부터. */
    @GetMapping("/privacy")
    PrivacyLog.Day privacy(@RequestParam LocalDate date) {
        return log.day(date);
    }
}

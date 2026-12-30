package study.air.staff;

import static study.air.staff.Duty.COUNSEL;
import static study.air.staff.Duty.FLIGHT;
import static study.air.staff.Duty.MONEY;
import static study.air.staff.Duty.PRIVACY;
import static study.air.staff.Duty.SALES;
import static study.air.staff.Duty.SYSTEM;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 연습용 직원. 맡은 일마다 한 명씩 두고, 비밀번호는 하나로 함께 쓰며 로그인 화면이 알려 준다. 실제로 쓸 서버라면 이 기능(air.practice)을 끄고 사람마다 계정을 만든다. */
@RestController
@ConditionalOnBooleanProperty({"air.seed", "air.practice"})
class PracticeStaff implements ApplicationRunner {
    record Account(String loginId, String name, List<Duty> duties) {
    }

    record Accounts(String password, List<Account> staff) {
    }

    /** 밤에 혼자 남는 당직 책임자는 모든 일을 맡되, 자기가 남긴 접속기록을 스스로 점검하지는 못한다. */
    private static final List<Account> STAFF = List.of(
            new Account("night", "당직 책임자", List.of(COUNSEL, FLIGHT, SALES, MONEY, SYSTEM)),
            new Account("flight", "운항 직원", List.of(FLIGHT)),
            new Account("counsel", "상담 직원", List.of(COUNSEL)),
            new Account("sales", "영업 직원", List.of(SALES)),
            new Account("money", "정산 직원", List.of(MONEY)),
            new Account("system", "시스템 직원", List.of(SYSTEM)),
            new Account("privacy", "개인정보 책임자", List.of(PRIVACY)));

    private final StaffMapper staff;
    private final PasswordEncoder passwords;
    private final String password;

    PracticeStaff(StaffMapper staff, PasswordEncoder passwords, @Value("${air.practice-password}") String password) {
        this.staff = staff;
        this.passwords = passwords;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (staff.count() > 0) {
            return;
        }
        String kept = passwords.encode(password);
        for (Account account : STAFF) {
            try {
                staff.add(account.loginId(), account.name(), kept);
                account.duties().forEach(duty -> staff.give(account.loginId(), duty));
            } catch (DuplicateKeyException e) {
                // 함께 켜진 다른 서버가 먼저 만들었다
            }
        }
    }

    @GetMapping("/api/practice/staff")
    Accounts staff() {
        return new Accounts(password, STAFF);
    }
}

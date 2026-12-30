package study.air.staff;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** 직원의 아이디와 비밀번호를 확인한다. 이어서 다섯 번 틀린 아이디는 10분 동안 맞는 비밀번호로도 들어오지 못한다. */
@Component
class StaffLogin implements AuthenticationProvider {
    static final int MOST = 5;
    static final Duration LOCK = Duration.ofMinutes(10);
    /** 틀렸는지, 막혔는지, 없는 아이디인지 가려 말하지 않는다. 가려 말하면 어떤 아이디가 있는지 알아낼 수 있다. */
    private static final String NO = "아이디나 비밀번호가 맞지 않습니다. 이어서 다섯 번 틀린 아이디는 10분 동안 들어올 수 없습니다.";

    private final StaffMapper staff;
    private final PasswordEncoder passwords;
    private final Clock clock;
    private final String nobody;   // 없는 아이디를 적어도 있는 아이디만큼 걸리게, 견줄 비밀번호를 하나 만들어 둔다

    StaffLogin(StaffMapper staff, PasswordEncoder passwords, Clock clock) {
        this.staff = staff;
        this.passwords = passwords;
        this.clock = clock;
        this.nobody = passwords.encode("nobody");
    }

    @Override
    public Authentication authenticate(Authentication typed) {
        LocalDateTime now = LocalDateTime.now(clock);
        StaffMapper.Row row = staff.find(typed.getName());
        boolean open = row != null && staff.tried(row.id(), MOST, now, now.plus(LOCK)) == 1;   // 견주기 전에 센다. 견준 다음에 세면 한꺼번에 여러 번 찍어 다섯 번을 넘길 수 있다
        boolean right = passwords.matches(typed.getCredentials().toString(), row == null ? nobody : row.password());
        if (!open || !right) {
            throw new BadCredentialsException(NO);
        }
        staff.entered(row.id());
        Set<Duty> duties = EnumSet.noneOf(Duty.class);
        if (row.duties() != null) {
            Arrays.stream(row.duties().split(",")).map(Duty::valueOf).forEach(duties::add);
        }
        return UsernamePasswordAuthenticationToken.authenticated(new Staff(row.id(), row.loginId(), row.name(), duties), null,
                duties.stream().map(duty -> new SimpleGrantedAuthority(duty.name())).toList());
    }

    @Override
    public boolean supports(Class<?> type) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(type);
    }
}

package study.air.pnr;

import java.security.SecureRandom;

import org.springframework.stereotype.Component;

/** 6자리 예약번호. 헷갈리기 쉬운 0/O, 1/I는 쓰지 않는다. */
@Component
public class LocatorGenerator {
    private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private final SecureRandom random = new SecureRandom();

    public String next() {
        StringBuilder sb = new StringBuilder(6);
        for (int i = 0; i < 6; i++) {
            sb.append(LETTERS.charAt(random.nextInt(LETTERS.length())));
        }
        return sb.toString();
    }
}

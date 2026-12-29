package study.air.sale;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param requireLine 특가 예약에 입장 순서가 필요한지. 대기열이 없을 때와 속도를 비교할 때만 끈다.
 * @param stay        입장한 뒤 예약을 마칠 시간
 * @param gone        이만큼 소식이 없으면 창을 닫고 떠난 것으로 본다
 */
@ConfigurationProperties("air.sale")
public record SaleProperties(boolean requireLine, Duration stay, Duration gone) {
}

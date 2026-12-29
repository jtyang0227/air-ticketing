package study.air.sale;

import java.time.LocalDateTime;

public record Sale(long id, String name, LocalDateTime opensAt, LocalDateTime closesAt, int admitLimit) {
}

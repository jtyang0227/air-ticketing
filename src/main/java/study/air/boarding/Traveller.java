package study.air.boarding;

import java.time.LocalDate;
import java.time.LocalDateTime;

import study.air.fare.PassengerType;

/** 한 편에 탈 승객 한 명과 그 편의 쿠폰. boughtSeat은 미리 산 자리이고, 아직 수속하지 않았으면 seatNo부터 비어 있다. 유아는 자리가 없고 adultNo의 어른이 안는다. */
record Traveller(int passengerNo, PassengerType type, LocalDate birthDate, String lastName, String firstName, Integer adultNo,
                 String ticketNo, int couponNo, String status, String boughtSeat, String seatNo, Integer sequenceNo, LocalDateTime boardedAt) {
    /** 비상구 옆에는 유아를 안지 않은 EXIT_ROW_AGE 이상만 앉는다. 어른은 생일을 적지 않아도 되므로, 적었을 때만 나이를 본다. */
    boolean fitForExit(boolean holdsInfant, LocalDate day) {
        return type == PassengerType.ADULT && !holdsInfant && (birthDate == null || !birthDate.plusYears(CheckIn.EXIT_ROW_AGE).isAfter(day));
    }
}

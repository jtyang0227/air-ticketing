package study.air.boarding;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import study.air.common.BookingException;

/** 한 편에서 자리를 고르는 규칙. 탑승 수속할 때와 미리 살 때 똑같이 본다. taken은 남이 앉거나 산 자리이고, 고를 때마다 늘어난다. */
record Seating(Cabin cabin, Set<String> taken, List<Traveller> party, LocalDate day, boolean helpsAtExit) {

    /** 자리에 앉는 승객. 안고 타는 유아는 자리가 없다. */
    Traveller passenger(int passengerNo) {
        return party.stream().filter(p -> p.passengerNo() == passengerNo && p.adultNo() == null).findFirst()
                .orElseThrow(() -> BookingException.invalid("PASSENGER_NOT_FOUND", "자리에 앉을 승객이 아닙니다."));
    }

    /** 일행끼리 맞바꿀 수 있도록, 지금 자리에서 먼저 일어난다. */
    void leave(Traveller who) {
        taken.remove(who.seatNo());
        taken.remove(who.boughtSeat());
    }

    void take(Traveller who, String seatNo) {
        if (!cabin.seats().contains(seatNo)) {
            throw BookingException.invalid("NO_SUCH_SEAT", seatNo + "는 이 비행기에 없는 자리입니다.");
        }
        if (!taken.add(seatNo)) {
            throw BookingException.conflict("SEAT_TAKEN", seatNo + "는 방금 다른 손님이 골랐습니다. 다른 자리를 골라 주세요.");
        }
        if (cabin.exit(seatNo) && !seatNo.equals(who.boughtSeat())) {   // 비상구 옆을 산 손님에게는 살 때 이미 물었다
            requireHelper(who);
        }
    }

    /** 따로 고르지 않은 일행을 가장 가까이 모여 앉을 곳에 앉힌다. */
    List<String> anywhere(int people) {
        return Cabin.together(cabin.seats().stream().filter(s -> !taken.contains(s) && !cabin.exit(s)).toList(), people);
    }

    private void requireHelper(Traveller who) {
        boolean holdsInfant = party.stream().anyMatch(p -> p.adultNo() != null && p.adultNo() == who.passengerNo());
        if (!who.fitForExit(holdsInfant, day)) {
            throw BookingException.conflict("EXIT_ROW", "비상구 옆자리에는 유아를 안지 않은 " + CheckIn.EXIT_ROW_AGE + "세 이상만 앉을 수 있습니다.");
        }
        if (!helpsAtExit) {
            throw BookingException.invalid("EXIT_ROW_CONSENT", "비상구 옆자리에 앉으려면 비상시에 승무원을 돕겠다고 확인해 주셔야 합니다.");
        }
    }
}

package study.air.pnr;

import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Component;

import study.air.common.BookingException;
import study.air.flight.FlightMapper;
import study.air.flight.SeatClass;

/** 좌석을 잡고 돌려준다. 늘 같은 순서로 잠가서, 두 예약이 서로를 기다리며 멈추는 일(교착)을 막는다. */
@Component
public class Seats {
    private static final Comparator<SeatClass> ORDER =
            Comparator.comparing(SeatClass::flightId).thenComparing(SeatClass::bookingClass);

    private final FlightMapper flights;
    private final Waitlist waitlist;

    public Seats(FlightMapper flights, Waitlist waitlist) {
        this.flights = flights;
        this.waitlist = waitlist;
    }

    /** 하나라도 모자라면 예외가 나고, 부른 쪽 트랜잭션이 앞서 잡은 좌석까지 되돌린다. */
    public void take(List<SeatClass> wanted, int count) {
        wanted.stream().sorted(ORDER).forEach(seat -> {
            if (flights.takeSeats(seat.flightId(), seat.bookingClass(), count) == 0) {
                throw BookingException.conflict("NO_SEATS", seat.bookingClass() + " 등급에 남은 좌석이 모자랍니다.");
            }
        });
    }

    /** 돌아온 좌석은 다시 팔기 전에 대기 손님에게 먼저 준다. 줄을 잠근 채로 하므로 그사이 다른 사람이 가져가지 못한다. */
    public void giveBack(List<SeatClass> returned, int count) {
        List<SeatClass> sorted = returned.stream().sorted(ORDER).toList();
        sorted.forEach(seat -> flights.returnSeats(seat.flightId(), seat.bookingClass(), count));
        sorted.forEach(waitlist::offer);
    }

    public void swap(SeatClass from, SeatClass to, int count) {
        if (ORDER.compare(to, from) < 0) {
            take(List.of(to), count);
            giveBack(List.of(from), count);
        } else {
            giveBack(List.of(from), count);
            take(List.of(to), count);
        }
    }
}

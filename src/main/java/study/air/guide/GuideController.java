package study.air.guide;

import java.time.Duration;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import study.air.boarding.CheckIn;
import study.air.disruption.Rebooking;
import study.air.fare.PassengerType;
import study.air.flight.FlightService;
import study.air.pnr.PnrService;
import study.air.pnr.Waitlist;
import study.air.ticket.TicketDesk;

/** 이용 안내에 적는 숫자. 화면에 손으로 적으면 규칙을 고칠 때 어긋나므로, 코드가 실제로 쓰는 값을 그대로 준다. */
@RestController
class GuideController {
    /** 이름 끝의 Minutes는 분, Days는 날이다. */
    record Guide(int maxSeats, int groupFrom, long salesCloseMinutes, long checkInOpensMinutes, long checkInClosesMinutes, int exitRowAge,
                 int infantBelow, int childBelow, long waitlistPayMinutes, long waitlistCloseMinutes, int toldDelayMinutes, int waivedDelayMinutes,
                 int waivedDays) {
    }

    @GetMapping("/api/guide")
    Guide guide() {
        return new Guide(FlightService.MAX_SEATS, PnrService.GROUP, minutes(FlightService.SALES_CLOSE), minutes(FlightService.CHECK_IN_OPENS),
                minutes(FlightService.CHECK_IN_CLOSES), CheckIn.EXIT_ROW_AGE, PassengerType.HELD_INFANT.below(), PassengerType.CHILD.below(),
                minutes(Waitlist.HOLD), minutes(Waitlist.CLOSE), Rebooking.TOLD_DELAY, Rebooking.WAIVED_DELAY, TicketDesk.WAIVED_DAYS);
    }

    private static long minutes(Duration time) {
        return time.toMinutes();
    }
}

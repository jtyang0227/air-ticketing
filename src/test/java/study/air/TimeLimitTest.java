package study.air;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import study.air.common.WorkQueue;
import study.air.pnr.BookingRequest;
import study.air.pnr.Pnr;
import study.air.pnr.Pnr.Closing;
import study.air.pnr.Pnr.Status;
import study.air.pnr.PnrService;
import study.air.pnr.TimeLimit;
import study.air.ticket.PaymentRecovery;
import study.air.ticket.TicketService;

/** 발권 시한과 취소표 대기. */
class TimeLimitTest extends AirTest {
    @Autowired PnrService pnrs;
    @Autowired TicketService tickets;
    @Autowired TimeLimit timeLimit;
    @Autowired PaymentRecovery recovery;
    @Autowired WorkQueue work;

    @Test
    void 운임마다_다른_시한이_지나면_좌석을_거둔다() {
        Pnr sale = book(flight("ZX901", day.atTime(9, 0), "K", 4), "K", 2, false);
        Pnr save = book(flight("ZX101", day.atTime(9, 0), "M", 4), "M", 1, false);

        forward(Duration.ofMinutes(9));
        assertThat(retrieve(sale).status()).isEqualTo(Status.HELD);
        forward(Duration.ofMinutes(2));
        assertThat(retrieve(sale).status()).isEqualTo(Status.CANCELLED);
        assertThat(retrieve(sale).cancelReason()).isEqualTo(Closing.TIME_LIMIT);
        assertThat(retrieve(save).status()).isEqualTo(Status.HELD);
        forward(Duration.ofHours(3));
        assertThat(retrieve(save).status()).isEqualTo(Status.CANCELLED);
    }

    @Test
    void 취소표는_먼저_기다린_손님부터_인원이_맞는_대로_확정한다() {
        long flight = flight("ZX901", day.atTime(9, 0), "K", 2);
        Pnr holder = book(flight, "K", 2, false);
        assertCode("NO_SEATS", () -> book(flight, "K", 1, false));
        Pnr family = book(flight, "K", 3, true);
        Pnr first = book(flight, "K", 1, true);
        Pnr second = book(flight, "K", 1, true);
        Pnr third = book(flight, "K", 1, true);
        assertThat(first.status()).isEqualTo(Status.WAITLISTED);
        assertThat(first.total()).isNull();
        assertCode("WAITLISTED_PNR", () -> tickets.pay(first.locator(), "HONG", 0, new TicketService.Card("test-0001", "key-00000001")));

        forward(Duration.ofMinutes(11));

        assertThat(retrieve(holder).status()).isEqualTo(Status.CANCELLED);
        assertThat(retrieve(family).status()).isEqualTo(Status.WAITLISTED);
        assertThat(retrieve(first).status()).isEqualTo(Status.HELD);
        assertThat(retrieve(second).status()).isEqualTo(Status.HELD);
        assertThat(retrieve(third).status()).isEqualTo(Status.WAITLISTED);
        assertThat(available(flight, "K")).isZero();
        assertThat(retrieve(first).total()).isEqualTo(19_900 + 12_700);
        assertThat(work.open()).extracting(WorkQueue.Item::kind).containsExactly(WorkQueue.Kind.WAITLIST_CONFIRMED, WorkQueue.Kind.WAITLIST_CONFIRMED);
        // 화면을 보고 있지 않은 손님이므로 특가라도 두 시간을 준다.
        assertThat(Duration.between(LocalDateTime.now(clock), retrieve(first).ticketingLimit())).isBetween(Duration.ofMinutes(119), Duration.ofMinutes(121));
        assertThat(tickets.pay(first.locator(), "HONG", 32_600, new TicketService.Card("test-0001", "key-00000002")).status()).isEqualTo(Status.TICKETED);
    }

    @Test
    void 좌석이_있으면_대기로_받지_않고_출발이_다가오면_대기를_거둔다() {
        long flight = flight("ZX901", day.atTime(9, 0), "K", 1);
        assertCode("SEATS_AVAILABLE", () -> book(flight, "K", 1, true));
        Pnr holder = book(flight, "K", 1, false);
        tickets.pay(holder.locator(), "HONG", holder.total(), new TicketService.Card("test-0001", "key-00000001"));
        Pnr waiting = book(flight, "K", 1, true);

        clock.forward(Duration.between(LocalDateTime.now(clock), day.atTime(6, 1)));
        timeLimit.run();

        assertThat(retrieve(waiting).status()).isEqualTo(Status.CANCELLED);
        assertThat(available(flight, "K")).isZero();
    }

    @Test
    void 여러_서버가_함께_거둬도_좌석은_한_번만_돌아가고_대기도_한_번만_확정된다() throws Exception {
        long flight = flight("ZX901", day.atTime(9, 0), "K", 20);
        List<Pnr> held = IntStream.range(0, 20).mapToObj(i -> book(flight, "K", 1, false)).toList();
        List<Pnr> waiting = IntStream.range(0, 5).mapToObj(i -> book(flight, "K", 1, true)).toList();
        clock.forward(Duration.ofMinutes(11));

        List<String> outcome = together(4, i -> timeLimit.run());

        assertThat(outcome).containsOnly("OK");
        assertThat(held).allMatch(p -> retrieve(p).status() == Status.CANCELLED);
        assertThat(waiting).allMatch(p -> retrieve(p).status() == Status.HELD);
        assertThat(available(flight, "K")).isEqualTo(15);
    }

    @Test
    void 결제하는_중인_예약은_시한이_지나도_거두지_않는다() {
        Pnr paying = book(flight("ZX901", day.atTime(9, 0), "K", 4), "K", 1, false);
        tickets.pay(paying.locator(), "HONG", paying.total(), new TicketService.Card("test-0003", "key-00000001"));

        forward(Duration.ofMinutes(11));
        assertThat(retrieve(paying).status()).isEqualTo(Status.TICKETING);
        recovery.finishBefore(LocalDateTime.now(clock));
        assertThat(retrieve(paying).status()).isEqualTo(Status.TICKETED);
    }

    @Test
    void 단체_예약은_직원에게_먼저_알리고_하루_뒤에_거둔다() {
        Pnr group = book(flight("ZX101", day.atTime(9, 0), "Y", 9), "Y", 7, false);

        forward(Duration.ofHours(25));
        forward(Duration.ofHours(1));
        assertThat(retrieve(group).status()).isEqualTo(Status.HELD);
        assertThat(work.open()).extracting(WorkQueue.Item::locator).containsExactly(group.locator());
        forward(Duration.ofHours(24));
        assertThat(retrieve(group).status()).isEqualTo(Status.CANCELLED);
    }

    private Pnr book(long flight, String bookingClass, int adults, boolean waitlist) {
        var passengers = IntStream.range(0, adults).mapToObj(i -> adult()).toList();
        return pnrs.book(new BookingRequest(List.of(seg(flight, bookingClass)), passengers, "010-0000-0000", null, waitlist));
    }

    private Pnr retrieve(Pnr pnr) {
        return pnrs.retrieve(pnr.locator(), "HONG");
    }

    private void forward(Duration time) {
        clock.forward(time);
        timeLimit.run();
    }
}

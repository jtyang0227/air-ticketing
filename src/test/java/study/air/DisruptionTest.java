package study.air;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.disruption.Disruption.Reason;
import study.air.disruption.Disruptions;
import study.air.disruption.Operations;
import study.air.disruption.Rebooking;
import study.air.flight.FlightService;
import study.air.flight.SeatClass;
import study.air.notice.MessageCompany;
import study.air.notice.Notices;
import study.air.pnr.BookingRequest;
import study.air.pnr.Pnr;
import study.air.pnr.Pnr.Closing;
import study.air.pnr.Pnr.Status;
import study.air.pnr.PnrService;
import study.air.ticket.PaymentRecovery;
import study.air.ticket.TicketMapper;
import study.air.ticket.TicketService;

/** 결항과 지연. 좌석과 돈이 맞는지는 AirTest가 시험마다 끝에 확인한다. */
class DisruptionTest extends AirTest {
    @Autowired PnrService pnrs;
    @Autowired TicketService tickets;
    @Autowired FlightService search;
    @Autowired Disruptions disruptions;
    @Autowired Rebooking rebooking;
    @Autowired Notices notices;
    @Autowired PaymentRecovery recovery;
    @Autowired TransactionTemplate tx;
    @MockitoSpyBean TicketMapper ticketMapper;
    @MockitoSpyBean MessageCompany messages;

    // ---------- 판매 ----------

    @Test
    void 결항하면_찾아지지도_팔리지도_않고_돌아온_좌석도_다시_팔리지_않는다() {
        long lost = flight("ZX101", day.atTime(9, 0), "Y", 9);
        Pnr held = pnrs.book(request(List.of(seg(lost, "Y")), adult(), adult()));

        disruptions.cancel(lost, Reason.WEATHER);

        assertThat(search.search("GMP", "CJU", day, 1)).isEmpty();
        assertCode("FLIGHT_CANCELLED", () -> pnrs.book(request(List.of(seg(lost, "Y")), adult())));
        assertCode("FLIGHT_CANCELLED", () -> tickets.pay(held.locator(), "HONG", held.total(), card(1)));
        rebooking.run();
        assertThat(retrieve(held).status()).isEqualTo(Status.CANCELLED);
        assertThat(retrieve(held).cancelReason()).isEqualTo(Closing.DISRUPTION);
        assertThat(sms()).containsExactly("[ZX항공] " + time(day.atTime(9, 0)) + " ZX101편이 날씨 때문에 결항됐습니다. 결제 전인 예약은 취소했고, 나간 돈은 없습니다. 예약번호 " + held.locator());
        assertCode("ALREADY_CANCELLED", () -> disruptions.cancel(lost, Reason.WEATHER));
    }

    @Test
    void 결항을_알린_뒤에는_줄을_서던_예약도_들어오지_못한다() throws Exception {
        for (int round = 0; round < 5; round++) {
            long lost = flight("ZX10" + round, day.atTime(9, round), "Y", 200);
            List<Integer> soldThen = new ArrayList<>();

            together(60, i -> {
                if (i == 30) {
                    disruptions.cancel(lost, Reason.WEATHER);
                    soldThen.add(on(lost));
                } else {
                    pnrs.book(request(List.of(seg(lost, "Y")), adult()));
                }
            });

            assertThat(on(lost)).isEqualTo(soldThen.getFirst());
            rebooking.run();
            assertThat(on(lost)).isZero();
        }
    }

    // ---------- 옮기기 ----------

    @Test
    void 항공권이_있으면_일행이_함께_앉을_수_있는_가장_이른_편으로_옮기고_돈은_움직이지_않는다() {
        long lost = flight("ZX101", day.atTime(9, 0), "Y", 9);
        flight("ZX103", day.atTime(10, 30), "Y", 1);
        long next = flight("ZX105", day.atTime(12, 30), "M", 5);
        flight("ZX107", day.atTime(15, 0), "Y", 9);
        Pnr paid = ticketed(lost, "Y", adult(), adult(), infant(1));
        jdbc.update("UPDATE coupon SET status = 'CKIN' WHERE ticket_no = ?", paid.tickets().getFirst().ticketNo());

        disruptions.cancel(lost, Reason.WEATHER);
        rebooking.run();

        Pnr moved = retrieve(paid);
        assertThat(moved.status()).isEqualTo(Status.TICKETED);
        assertThat(moved.segments()).singleElement().satisfies(s -> {
            assertThat(s.seat()).isEqualTo(new SeatClass(next, "M"));
            assertThat(s.waived()).isTrue();
        });
        assertThat(available(next, "M")).isEqualTo(3);
        assertThat(moved.total()).isEqualTo(paid.total());
        assertThat(moved.fare()).containsExactlyInAnyOrderElementsOf(paid.fare());
        assertThat(moved.tickets().stream().filter(t -> t.status().equals("ISSUED"))).hasSize(3)
                .allSatisfy(t -> assertThat(paid.tickets()).extracting(Pnr.Ticket::ticketNo).contains(t.originalNo()))
                .allSatisfy(t -> assertThat(t.coupons()).singleElement().satisfies(c -> assertThat(c.flightNo() + c.status()).isEqualTo("ZX105OPEN")));
        assertThat(moved.troubles()).singleElement().satisfies(t -> {
            assertThat(t.flightNo() + " " + t.reason() + " " + t.movedTo()).isEqualTo("ZX101 WEATHER ZX105");
            assertThat(sms()).containsExactly(t.message());
        });
        assertThat(sms()).containsExactly("[ZX항공] %s ZX101편이 날씨 때문에 결항됐습니다. %s ZX105편으로 좌석을 옮겨 두었습니다. 다른 편으로 바꾸거나 모두 환불받으셔도 수수료가 없습니다. 예약번호 %s"
                .formatted(time(day.atTime(9, 0)), time(day.atTime(12, 30)), paid.locator()));
    }

    @Test
    void 먼저_예약한_손님부터_옮기고_자리가_없으면_손님이_고르게_한다() {
        long lost = flight("ZX101", day.atTime(9, 0), "Y", 9);
        flight("ZX105", day.atTime(12, 30), "Y", 2);
        long later = flight("ZX105", day.plusDays(2).atTime(12, 30), "Y", 9);
        Pnr first = ticketed(lost, "Y", adult());
        Pnr family = ticketed(lost, "Y", adult(), adult(), adult());
        Pnr last = ticketed(lost, "Y", adult());

        disruptions.cancel(lost, Reason.AIRPORT);
        rebooking.run();

        assertThat(flightOf(first)).isEqualTo("ZX105");
        assertThat(flightOf(last)).isEqualTo("ZX105");
        assertThat(flightOf(family)).isEqualTo("ZX101");
        Operations board = disruptions.on(day);
        assertThat(board.choosing()).extracting(Operations.Choosing::locator).containsExactly(family.locator());
        assertThat(board.flights().getFirst()).satisfies(f -> assertThat(List.of(f.seats(), f.booked(), f.remaining(), f.moved(), f.choice())).containsExactly(9, 3, 0, 2, 1));

        tickets.reissue(family.locator(), "HONG", 1, new SeatClass(later, "Y"), 0, null);
        assertThat(disruptions.on(day).choosing()).isEmpty();
        assertThat(available(later, "Y")).isEqualTo(6);
    }

    @Test
    void 특가_손님은_일반_좌석으로_옮기지만_규정은_산_그대로이고_한_번은_수수료_없이_고른다() {
        long lost = flight("ZX901", day.atTime(9, 0), "K", 9);
        flight("ZX903", day.atTime(10, 30), "K", 9);
        long next = flight("ZX105", day.atTime(12, 30), "Y", 9);
        long wanted = flight("ZX107", day.plusDays(7).atTime(9, 0), "M", 9);
        long tooFar = flight("ZX109", day.plusDays(8).atTime(9, 0), "M", 9);
        Pnr paid = ticketed(lost, "K", adult());
        assertCode("REISSUE_NOT_ALLOWED", () -> tickets.reissueQuote(paid.locator(), "HONG", 1, new SeatClass(next, "Y")));

        disruptions.cancel(lost, Reason.MAINTENANCE);
        rebooking.run();

        assertThat(retrieve(paid).segments().getFirst().seat()).isEqualTo(new SeatClass(next, "Y"));
        assertCode("REISSUE_NOT_ALLOWED", () -> tickets.reissueQuote(paid.locator(), "HONG", 1, new SeatClass(tooFar, "M")));
        assertThat(tickets.reissueQuote(paid.locator(), "HONG", 1, new SeatClass(wanted, "M")).charge()).isZero();
        assertThat(tickets.reissue(paid.locator(), "HONG", 1, new SeatClass(wanted, "M"), 0, null).total()).isEqualTo(paid.total());
        assertCode("REISSUE_NOT_ALLOWED", () -> tickets.reissueQuote(paid.locator(), "HONG", 1, new SeatClass(next, "Y")));
        assertThat(tickets.refundQuote(paid.locator(), "HONG").total()).isEqualTo(11_700);   // 다시 특가 규정: 세금만
    }

    @Test
    void 결항한_손님은_특가여도_예매수수료까지_낸_돈을_모두_돌려받는다() {
        long lost = flight("ZX901", day.atTime(9, 0), "K", 9);
        long back = flight("ZX902", day.plusDays(1).atTime(9, 0), "K", 9);
        Pnr paid = ticketed(List.of(seg(lost, "K"), seg(back, "K")), adult(), child());

        disruptions.cancel(lost, Reason.AIRLINE);
        rebooking.run();
        long all = tickets.refundQuote(paid.locator(), "HONG").total();
        Pnr refunded = tickets.refund(paid.locator(), "HONG", all);

        assertThat(all).isEqualTo(paid.total());
        assertThat(refunded.refunded()).isEqualTo(paid.total());
        assertThat(available(back, "K")).isEqualTo(9);
    }

    @Test
    void 돌아오는_편과_겹치면_옮기지_않고_함께_결항했으면_차례로_옮긴다() {
        long go = flight("ZX101", day.atTime(9, 0), "Y", 9);
        flight("ZX105", day.atTime(13, 0), "Y", 9);
        long goNext = flight("ZX101", day.plusDays(1).atTime(9, 0), "Y", 9);
        long back = flight("ZX102", "CJU", "GMP", day.atTime(14, 0), "Y", 9);
        long backNext = flight("ZX102", "CJU", "GMP", day.plusDays(1).atTime(14, 0), "Y", 9);
        Pnr dayTrip = ticketed(List.of(seg(go, "Y"), seg(back, "Y")), adult());

        disruptions.cancel(go, Reason.WEATHER);
        rebooking.run();
        assertThat(retrieve(dayTrip).segments()).extracting(Pnr.Segment::flightNo).containsExactly("ZX101", "ZX102");
        assertThat(retrieve(dayTrip).segments().getFirst().cancelled()).isTrue();

        disruptions.cancel(back, Reason.WEATHER);
        rebooking.run();
        assertThat(retrieve(dayTrip).segments().getLast().flightId()).isEqualTo(backNext);
        // 돌아오는 편이 내일로 옮겨졌으니 이제 가는 편도 내일로 고를 수 있다.
        assertThat(tickets.reissue(dayTrip.locator(), "HONG", 1, new SeatClass(goNext, "Y"), 0, null).segments().getFirst().flightId()).isEqualTo(goNext);

        Pnr other = ticketed(List.of(seg(goNext, "Y"), seg(backNext, "Y")), adult());
        flight("ZX101", day.plusDays(2).atTime(9, 0), "Y", 9);
        flight("ZX102", "CJU", "GMP", day.plusDays(2).atTime(14, 0), "Y", 9);
        disruptions.cancel(goNext, Reason.WEATHER);
        disruptions.cancel(backNext, Reason.WEATHER);
        rebooking.run();
        assertThat(retrieve(other).segments()).extracting(s -> s.departureAt().toLocalDate()).containsOnly(day.plusDays(2));
    }

    // ---------- 도중에 생기는 일 ----------

    @Test
    void 결제하는_중에_결항하면_항공권을_만들지_않고_돈을_돌려준다() {
        long lost = flight("ZX101", day.atTime(9, 0), "Y", 9);
        flight("ZX105", day.atTime(12, 30), "Y", 9);
        Pnr held = pnrs.book(request(List.of(seg(lost, "Y")), adult()));
        tickets.pay(held.locator(), "HONG", held.total(), new TicketService.Card("test-0003", "key-00000001"));

        disruptions.cancel(lost, Reason.WEATHER);
        rebooking.run();
        assertThat(retrieve(held).status()).isEqualTo(Status.TICKETING);
        assertThat(disruptions.on(day).flights().getFirst().remaining()).isEqualTo(1);

        recovery.finishBefore(LocalDateTime.now(clock));
        rebooking.run();
        assertThat(retrieve(held).status()).isEqualTo(Status.CANCELLED);
        assertThat(retrieve(held).cancelReason()).isEqualTo(Closing.DISRUPTION);
        assertThat(jdbc.queryForObject("SELECT SUM(CASE type WHEN 'APPROVE' THEN amount ELSE -amount END) FROM pg_transaction", Long.class)).isZero();
    }

    @Test
    void 알린_지_오래된_결항에_남은_예약은_1분마다_도는_차례가_처리한다() {
        long lost = flight("ZX101", day.atTime(9, 0), "Y", 9);
        flight("ZX105", day.atTime(12, 30), "Y", 9);
        Pnr paid = ticketed(lost, "Y", adult());
        disruptions.cancel(lost, Reason.WEATHER);
        clock.forward(Duration.ofMinutes(11));   // 서버가 모두 꺼져 있었다

        rebooking.runJustAnnounced();
        assertThat(flightOf(paid)).isEqualTo("ZX101");
        rebooking.run();
        assertThat(flightOf(paid)).isEqualTo("ZX105");
    }

    @Test
    void 추가_요금을_결제하는_동안_새_편이_결항하면_원래_편에_남고_돈을_돌려준다() {
        long kept = flight("ZX101", day.atTime(9, 0), "M", 9);
        long lost = flight("ZX105", day.atTime(12, 30), "Y", 9);
        Pnr paid = ticketed(kept, "M", adult());
        long charge = tickets.reissueQuote(paid.locator(), "HONG", 1, new SeatClass(lost, "Y")).charge();
        tickets.reissue(paid.locator(), "HONG", 1, new SeatClass(lost, "Y"), charge, new TicketService.Card("test-0003", "key-00000009"));

        disruptions.cancel(lost, Reason.WEATHER);
        recovery.finishBefore(LocalDateTime.now(clock));
        rebooking.run();

        assertThat(retrieve(paid).status()).isEqualTo(Status.TICKETED);
        assertThat(flightOf(paid)).isEqualTo("ZX101");
        assertThat(count("notice")).isZero();
    }

    @Test
    void 여러_서버가_함께_처리해도_예약마다_한_번만_옮기고_문자도_한_번만_간다() throws Exception {
        long one = flight("ZX101", day.atTime(9, 0), "Y", 30);
        long two = flight("ZX103", day.atTime(9, 30), "Y", 30);
        long next = flight("ZX105", day.atTime(12, 30), "Y", 25);
        List<Pnr> paid = IntStream.range(0, 30).mapToObj(i -> ticketed(i % 2 == 0 ? one : two, "Y", adult())).toList();
        disruptions.cancel(one, Reason.WEATHER);
        disruptions.cancel(two, Reason.WEATHER);

        assertThat(together(4, i -> {
            rebooking.run();
            notices.run();
        })).containsOnly("OK");
        rebooking.run();
        notices.run();

        assertThat(available(next, "Y")).isZero();
        assertThat(paid.stream().map(this::retrieve).filter(p -> p.segments().getFirst().flightId() == next)).hasSize(25)
                .allSatisfy(p -> assertThat(p.tickets()).hasSize(2));
        for (long lost : List.of(one, two)) {
            assertThat(jdbc.queryForList("""
                    SELECT h.outcome FROM disruption_pnr h JOIN disruption d ON d.id = h.disruption_id WHERE d.flight_id = ? ORDER BY h.pnr_id""", String.class, lost))
                    .as("한 편 안에서는 먼저 예약한 손님이 먼저다").isSortedAccordingTo(Comparator.reverseOrder());
        }
        assertThat(count("disruption_pnr")).isEqualTo(30);
        assertThat(count("notice")).isEqualTo(30);
        assertThat(count("sms_message")).isEqualTo(30);
    }

    @Test
    void 다른_서버가_맡은_편은_기다리지_않고_다음_편을_처리한다() {
        long theirs = flight("ZX101", day.atTime(9, 0), "Y", 9);
        long ours = flight("ZX103", day.atTime(9, 30), "Y", 9);
        flight("ZX105", day.atTime(12, 30), "Y", 9);
        Pnr one = ticketed(theirs, "Y", adult());
        Pnr two = ticketed(ours, "Y", adult());
        disruptions.cancel(theirs, Reason.WEATHER);
        disruptions.cancel(ours, Reason.WEATHER);

        tx.executeWithoutResult(s -> {
            jdbc.queryForList("SELECT id FROM disruption WHERE flight_id = ? FOR UPDATE", theirs);
            CompletableFuture.runAsync(rebooking::run).orTimeout(10, TimeUnit.SECONDS).join();
        });
        assertThat(flightOf(one)).isEqualTo("ZX101");
        assertThat(flightOf(two)).isEqualTo("ZX105");

        rebooking.run();
        assertThat(flightOf(one)).isEqualTo("ZX105");
    }

    @Test
    void 한_예약에서_막혀도_나머지는_옮기고_다음_차례에_다시_한다() {
        long lost = flight("ZX101", day.atTime(9, 0), "Y", 9);
        long next = flight("ZX105", day.atTime(12, 30), "Y", 9);
        Pnr stuck = ticketed(lost, "Y", adult());
        Pnr fine = ticketed(lost, "Y", adult());
        doThrow(new QueryTimeoutException("DB가 늦습니다")).when(ticketMapper).issueFrom(eq(stuck.tickets().getFirst().ticketNo()), anyLong(), any());

        disruptions.cancel(lost, Reason.WEATHER);
        rebooking.run();
        assertThat(flightOf(stuck)).isEqualTo("ZX101");
        assertThat(flightOf(fine)).isEqualTo("ZX105");
        assertThat(available(next, "Y")).isEqualTo(8);

        reset(ticketMapper);
        rebooking.run();
        assertThat(flightOf(stuck)).isEqualTo("ZX105");
        assertThat(count("notice")).isEqualTo(2);
    }

    // 서버를 한 대씩 바꾸는 동안에는 결항을 모르는 옛 서버가 함께 돈다.

    @Test
    void 옛_서버가_환불하면서_좌석을_더해도_결항한_편은_다시_팔리지_않는다() {
        long lost = flight("ZX101", day.atTime(9, 0), "Y", 9);
        ticketed(lost, "Y", adult());
        disruptions.cancel(lost, Reason.WEATHER);

        assertThatThrownBy(() -> jdbc.update("UPDATE inventory SET available = available + 1 WHERE flight_id = ?", lost)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void 옛_서버가_뒤늦게_대기에_올린_예약도_다음_차례에_닫고_알린다() {
        long lost = flight("ZX101", day.atTime(9, 0), "Y", 9);
        disruptions.cancel(lost, Reason.WEATHER);
        rebooking.run();

        jdbc.update("UPDATE flight SET cancelled_at = NULL WHERE id = ?", lost);
        Pnr late = pnrs.book(new BookingRequest(List.of(seg(lost, "Y")), List.of(adult()), "010-0000-0000", null, true));
        jdbc.update("UPDATE flight SET cancelled_at = SYSTIMESTAMP WHERE id = ?", lost);
        rebooking.run();

        assertThat(retrieve(late).cancelReason()).isEqualTo(Closing.DISRUPTION);
        assertThat(sms()).singleElement().asString().contains("대기 신청을 닫았습니다");
    }

    // ---------- 문자 ----------

    @Test
    void 문자_회사가_받고도_답하지_못하면_다시_보내지만_손님은_한_번만_받는다() {
        long lost = flight("ZX101", day.atTime(9, 0), "Y", 9);
        pnrs.book(request(List.of(seg(lost, "Y")), adult()));
        disruptions.cancel(lost, Reason.WEATHER);
        rebooking.run();
        doAnswer(call -> {
            call.callRealMethod();
            throw new IllegalStateException("답을 받다가 끊겼습니다.");
        }).doCallRealMethod().when(messages).send(anyList());

        notices.run();
        assertThat(jdbc.queryForObject("SELECT COUNT(sent_at) FROM notice", Integer.class)).isZero();
        notices.run();
        assertThat(jdbc.queryForObject("SELECT COUNT(sent_at) FROM notice", Integer.class)).as("30초가 지나기 전에는 다시 보내지 않는다").isZero();
        clock.forward(Duration.ofSeconds(31));
        notices.run();
        assertThat(jdbc.queryForObject("SELECT COUNT(sent_at) FROM notice", Integer.class)).isEqualTo(1);
        assertThat(count("sms_message")).isEqualTo(1);
    }

    @Test
    void 보내지_못한_옛_소식은_새_소식이_생기면_보내지_않는다() {
        long lost = flight("ZX101", day.atTime(9, 0), "Y", 9);
        ticketed(lost, "Y", adult());
        disruptions.delay(lost, 90, Reason.WEATHER);
        rebooking.run();
        disruptions.cancel(lost, Reason.WEATHER);
        assertThat(disruptions.on(day).choosing()).as("지연만 알린 손님은 아직 고르는 손님이 아니다").isEmpty();
        rebooking.run();
        assertThat(disruptions.on(day).choosing()).hasSize(1);

        assertThat(sms()).singleElement().asString().contains("결항됐습니다. 하루 안에 뜨는 편에 빈자리가 없어 옮겨 드리지 못했습니다. 앞뒤 7일 안의 다른 편으로 바꾸거나");
    }

    // ---------- 지연 ----------

    @Test
    void 지연은_30분부터_알리고_한_시간부터_수수료_없이_바꾸며_예정_시각은_그대로_둔다() {
        long late = flight("ZX101", day.atTime(9, 0), "K", 9);
        Pnr paid = ticketed(late, "K", adult());

        assertThat(told(late, 20)).isEmpty();
        assertThat(told(late, 45)).singleElement().asString().contains("날씨 때문에 45분 늦은 " + time(day.atTime(9, 45)) + "에 출발합니다. 예약번호");
        assertThat(tickets.refundQuote(paid.locator(), "HONG").total()).isEqualTo(11_700);
        assertThat(told(late, 80)).singleElement().asString().contains("1시간 20분 늦은 " + time(day.atTime(10, 20)) + "에 출발합니다. 다른 편으로 바꾸거나 모두 환불받으셔도 수수료가 없습니다.");
        assertThat(tickets.refundQuote(paid.locator(), "HONG").total()).isEqualTo(paid.total());
        assertThat(told(late, 10)).as("전에 알린 손님에게는 당겨진 시각도 알린다").singleElement().asString().contains("10분 늦은 " + time(day.atTime(9, 10)));
        assertThat(told(late, 0)).singleElement().asString().contains("원래 시각대로 출발합니다.");

        assertThat(retrieve(paid).segments().getFirst().departureAt()).isEqualTo(day.atTime(9, 0));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM disruption", Integer.class)).as("바뀔 때마다 기록이 남는다").isEqualTo(5);
        assertThat(search.search("GMP", "CJU", day, 1).getFirst().delayMinutes()).isZero();
    }

    @Test
    void 조금_늦어도_다음_구간을_놓치면_수수료_없이_바꾼다() {
        long go = flight("ZX101", day.atTime(9, 0), "K", 9);
        long back = flight("ZX102", day.atTime(10, 40), "K", 9);
        Pnr paid = ticketed(List.of(seg(go, "K"), seg(back, "K")), adult());

        assertThat(told(go, 30)).singleElement().asString().contains("이어지는 ZX102편은 타실 수 없습니다. 다른 편으로 바꾸거나 모두 환불받으셔도 수수료가 없습니다.");
        assertThat(tickets.refundQuote(paid.locator(), "HONG").total()).isEqualTo(paid.total());
    }

    @Test
    void 떠난_편은_결항시킬_수_없고_늦어진_편은_실제로_떠날_때까지_출발_전_규정을_쓴다() {
        long late = flight("ZX101", day.atTime(9, 0), "M", 9);
        Pnr paid = ticketed(late, "M", adult());
        disruptions.delay(late, 40, Reason.CONNECTION);

        clock.forward(Duration.between(LocalDateTime.now(clock), day.atTime(9, 20)));
        assertThat(tickets.refundQuote(paid.locator(), "HONG").total()).isEqualTo(62_000 - 15_000 + 11_700);
        assertCode("PAST_DEPARTURE", () -> disruptions.delay(late, 10, Reason.CONNECTION));
        disruptions.delay(late, 30, Reason.CONNECTION);
        clock.forward(Duration.ofMinutes(30));
        assertThat(tickets.refundQuote(paid.locator(), "HONG").total()).isEqualTo(11_700);
        assertCode("DEPARTED", () -> disruptions.cancel(late, Reason.WEATHER));
    }

    @Test
    void 결항한_편을_기다리던_대기는_닫고_알린다() {
        long lost = flight("ZX901", day.atTime(9, 0), "K", 1);
        ticketed(lost, "K", adult());
        Pnr waiting = pnrs.book(new BookingRequest(List.of(seg(lost, "K")), List.of(adult()), "010-0000-0000", null, true));

        disruptions.cancel(lost, Reason.WEATHER);
        rebooking.run();

        assertThat(retrieve(waiting).cancelReason()).isEqualTo(Closing.DISRUPTION);
        assertThat(sms()).hasSize(2).anyMatch(m -> m.contains("결항됐습니다. 대기 신청을 닫았습니다. 예약번호 " + waiting.locator()));
    }

    private int keys;

    private TicketService.Card card(int no) {
        return new TicketService.Card("test-0001", "key-1000000" + no);
    }

    private Pnr ticketed(long flight, String bookingClass, BookingRequest.Passenger... passengers) {
        return ticketed(List.of(seg(flight, bookingClass)), passengers);
    }

    private Pnr ticketed(List<BookingRequest.Segment> segments, BookingRequest.Passenger... passengers) {
        Pnr held = pnrs.book(request(segments, passengers));
        return tickets.pay(held.locator(), "HONG", held.total(), new TicketService.Card("test-0001", "key-0000000" + ++keys));
    }

    private Pnr retrieve(Pnr pnr) {
        return pnrs.retrieve(pnr.locator(), "HONG");
    }

    private String flightOf(Pnr pnr) {
        return retrieve(pnr).segments().getFirst().flightNo();
    }

    /** 이 편에 살아 있는 예약의 수. */
    private int on(long flight) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM pnr_segment s JOIN pnr p ON p.id = s.pnr_id WHERE s.flight_id = ? AND p.status <> 'CANCELLED'", Integer.class, flight);
    }

    /** 지금까지 손님에게 간 문자. */
    private List<String> sms() {
        notices.run();
        return jdbc.queryForList("SELECT body FROM sms_message ORDER BY notice_id", String.class);
    }

    /** 이만큼 늦는다고 알렸을 때 새로 간 문자. */
    private List<String> told(long flight, int minutes) {
        int before = sms().size();
        disruptions.delay(flight, minutes, Reason.WEATHER);
        rebooking.run();
        List<String> all = sms();
        return all.subList(before, all.size());
    }

    private static String time(LocalDateTime at) {
        return "%d월 %d일 %02d:%02d".formatted(at.getMonthValue(), at.getDayOfMonth(), at.getHour(), at.getMinute());
    }
}

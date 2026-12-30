package study.air.desk;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import study.air.AirTest;
import study.air.boarding.CheckIn;
import study.air.boarding.Gate;
import study.air.disruption.Disruption.Reason;
import study.air.disruption.Disruptions;
import study.air.disruption.Rebooking;
import study.air.fare.PassengerType;
import study.air.flight.SeatClass;
import study.air.pnr.BookingRequest;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;
import study.air.ticket.Extras;
import study.air.ticket.TicketService;

/** 직원이 예약을 찾고, 그 예약에 있었던 일과 편마다의 승객을 본다. */
class LookupTest extends AirTest {
    @Autowired Lookup lookup;
    @Autowired PnrService pnrs;
    @Autowired TicketService tickets;
    @Autowired CheckIn checkIn;
    @Autowired Gate gate;
    @Autowired Disruptions disruptions;
    @Autowired Rebooking rebooking;
    private int keys;

    // ---------- 찾기 ----------

    @Test
    void 예약번호와_항공권_번호와_연락처와_이름_가운데_무엇을_적어도_찾는다() {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 9);
        Pnr kim = pay(book(flight, "Kim", "Yuna", "010-1234-5678"));
        Pnr martin = book(flight, "Martin", "Lee", "01087654321");
        String ticket = kim.tickets().getFirst().ticketNo();

        for (String words : List.of(kim.locator(), " " + kim.locator().toLowerCase() + " ", ticket, ticket.substring(0, 3) + "-" + ticket.substring(3),
                "01012345678", "010-1234-5678", "010 1234 5678", "5678", "kim", "Kim  Yu")) {
            assertThat(found(words, day)).as(words).containsExactly(kim.locator());
        }
        assertThat(found("martin", day)).as("여섯 글자 이름은 예약번호로 먼저 찾아 보고, 없으면 이름으로 찾는다").containsExactly(martin.locator());
        assertThat(found("8765-4321", day)).as("국번부터 적으면 전체 번호가 아니므로 찾지 못한다").isEmpty();
        assertThat(found("park", day)).isEmpty();
        for (String words : List.of("김유나", "12", "0'; --", "%")) {
            assertCode("LOOKUP", () -> lookup.find(words, day));
        }
    }

    @Test
    void 흔한_이름과_끝_네_자리는_고른_날에_떠나는_편에서만_찾는다() {
        long go = flight("ZX101", day.atTime(9, 0), "Y", 9);
        long back = flight("ZX102", "CJU", "GMP", day.plusDays(2).atTime(9, 0), "Y", 9);
        Pnr trip = pnrs.book(new BookingRequest(List.of(seg(go, "Y"), seg(back, "Y")), List.of(named("Kim", "Yuna"), infant(1)), "010-1234-5678", null, null));

        for (String words : List.of("kim", "5678")) {
            assertThat(found(words, day)).containsExactly(trip.locator());
            assertThat(found(words, day.plusDays(1))).isEmpty();
            assertThat(found(words, day.plusDays(2))).containsExactly(trip.locator());
        }
        assertThat(lookup.find("01012345678", day.plusDays(1)).found()).as("전체 번호는 모든 날에서 찾는다").singleElement().satisfies(f -> {
            assertThat(f.name()).isEqualTo("KIM YUNA");
            assertThat(f.people()).isEqualTo(2);
            assertThat(f.legs()).extracting(Lookup.Leg::flightNo).containsExactly("ZX101", "ZX102");
        });
    }

    @Test
    void 번호_하나에_예약이_많으면_새것부터_쉰_건만_주고_더_있다고_알린다() {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 60);
        List<String> locators = Stream.generate(() -> book(flight, "Kim", "Yuna", "010-1234-5678").locator()).limit(51).toList();

        for (String words : List.of("01012345678", "5678", "kim")) {
            Lookup.Result result = lookup.find(words, day);
            assertThat(result.more()).isTrue();
            assertThat(result.found()).extracting(Lookup.Found::locator).containsExactlyElementsOf(locators.reversed().subList(0, 50));
        }
    }

    // ---------- 이력 ----------

    @Test
    void 예약부터_탑승까지_있었던_일이_순서대로_남는다() {
        LocalDateTime departure = LocalDateTime.now(clock).withNano(0).plusHours(20);
        long flight = flight("ZX101", departure, "Y", 94);
        Pnr held = book(flight, "Kim", "Yuna", "010-1234-5678");
        assertCode("PAYMENT_FAILED", () -> pay(held, "test-0002"));
        pay(held);
        checkIn.checkIn(held.locator(), "KIM", 1, List.of(new CheckIn.Wish(1, "12A")), false);
        gate.board(flight, checkIn.passes(held.locator(), "KIM", 1).getFirst().code());

        assertThat(history(held)).containsExactly(
                "예약이 만들어졌습니다.",
                "101,700원으로 값을 매겨 적어 두었습니다.",
                "카드 결제 101,700원이 되지 않았습니다. 카드사가 승인을 거절했습니다.",
                "카드(끝 번호 0001)로 101,700원을 받았습니다.",
                "항공권 1장이 나왔습니다.",
                "ZX101편 탑승 수속을 1명이 마쳤습니다.",
                "ZX101편에 1명이 탔습니다.");
    }

    @Test
    void 결항으로_옮기고_환불한_일도_이력에_남는다() {
        long lost = flight("ZX101", day.atTime(9, 0), "Y", 9);
        flight("ZX103", day.atTime(11, 0), "Y", 9);
        Pnr paid = pay(book(lost, "Kim", "Yuna", "010-1234-5678"));
        disruptions.cancel(lost, Reason.WEATHER);
        rebooking.run();
        clock.forward(Duration.ofDays(1));
        tickets.refund(paid.locator(), "KIM", paid.total());

        List<String> history = history(paid);
        assertThat(history).filteredOn(text -> text.contains("항공권")).containsExactly(
                "항공권 1장이 나왔습니다.", "항공권 1장을 새 번호로 다시 냈습니다.", "항공권을 환불하고 예약을 닫았습니다.");
        assertThat(history).anyMatch(text -> text.contains("문자") && text.contains("ZX101편이 날씨 때문에 결항됐습니다"));
        assertThat(history.getLast()).isEqualTo("카드(끝 번호 0001)로 101,700원을 돌려주었습니다.");
        assertThat(lookup.open(paid.locator()).pnr().status()).isEqualTo(Pnr.Status.CANCELLED);
        assertCode("PNR_NOT_FOUND", () -> lookup.open("ZZZZZZ"));
    }

    @Test
    void 부가서비스를_사고_되돌린_일도_이력에_남고_승객_명단에는_짐의_무게와_산_자리가_나온다() {
        long flight = flight("ZX101", day.atTime(9, 0), "M", 94);
        long next = flight("ZX103", day.atTime(11, 0), "M", 94);
        Pnr paid = pay(pnrs.book(new BookingRequest(List.of(seg(flight, "M")), List.of(named("Kim", "Yuna"), infant(1), named("Kim", "Jiho")), "010-1234-5678", null, null)));
        clock.forward(Duration.ofMinutes(1));   // 같은 초에 생긴 일은 종류끼리 모이므로
        tickets.buyExtras(paid.locator(), "KIM", List.of(new Extras.Wish(3, 1, 10, "10B"), new Extras.Wish(1, 1, null, "10A")), false, 22_000,
                new TicketService.Card("test-0001", "key-1000000" + ++keys));

        assertThat(history(paid)).endsWith(
                "171,400원으로 값을 매겨 적어 두었습니다.",
                "카드(끝 번호 0001)로 22,000원을 받았습니다.",
                "부가서비스를 샀습니다. KIM YUNA ZX101편 자리 10A, KIM JIHO 1번째 구간 수하물 10kg, KIM JIHO ZX101편 자리 10B.");
        assertThat(lookup.boarders(flight)).extracting(b -> b.name() + " " + b.boughtSeat() + " " + b.bagKg())
                .containsExactly("HONG GILDONG null 0", "KIM JIHO 10B 25", "KIM YUNA 10A 15");

        disruptions.cancel(flight, Reason.WEATHER);
        rebooking.run();
        assertThat(history(paid)).contains("부가서비스를 되돌렸습니다. KIM YUNA ZX101편 자리 10A, KIM JIHO ZX101편 자리 10B.");
        assertThat(lookup.boarders(next)).extracting(b -> b.name() + " " + b.boughtSeat() + " " + b.bagKg())
                .containsExactly("HONG GILDONG null 0", "KIM JIHO null 25", "KIM YUNA null 15");
    }

    // ---------- 승객 명단 ----------

    @Test
    void 승객_명단에는_이름_순서로_자리와_탑승_여부와_대기가_나온다() {
        LocalDateTime departure = LocalDateTime.now(clock).withNano(0).plusHours(20);
        long flight = flight("ZX101", departure, "Y", 3);
        Pnr kim = pay(pnrs.book(new BookingRequest(List.of(seg(flight, "Y")), List.of(named("Kim", "Yuna"), infant(1)), "010-1234-5678", null, null)));
        checkIn.checkIn(kim.locator(), "KIM", 1, List.of(new CheckIn.Wish(1, "1A")), false);
        gate.board(flight, checkIn.passes(kim.locator(), "KIM", 1).getFirst().code());
        book(flight, "Ahn", "Jiho", "010-1111-1111");
        pnrs.cancel(book(flight, "Bae", "Suji", "010-2222-2222").locator(), "BAE");
        pnrs.book(new BookingRequest(List.of(seg(flight, "Y")), List.of(named("Cho", "Mina"), named("Cho", "Sua")), "010-3333-3333", null, true));

        assertThat(lookup.boarders(flight)).extracting(b -> b.name() + " " + b.status() + " " + b.seatNo() + " " + b.boarded()).containsExactly(
                "AHN JIHO HELD null false", "CHO MINA WAITLISTED null false", "CHO SUA WAITLISTED null false",
                "HONG GILDONG TICKETED null true", "KIM YUNA TICKETED 1A true");
    }

    // ---------- 도구 ----------

    private List<String> found(String words, LocalDate date) {
        Lookup.Result result = lookup.find(words, date);
        assertThat(result.more()).isFalse();
        return result.found().stream().map(Lookup.Found::locator).toList();
    }

    private List<String> history(Pnr pnr) {
        return lookup.open(pnr.locator()).history().stream().map(History.Event::text).toList();
    }

    private Pnr book(long flight, String lastName, String firstName, String phone) {
        return pnrs.book(new BookingRequest(List.of(seg(flight, "Y")), List.of(named(lastName, firstName)), phone, null, null));
    }

    private static BookingRequest.Passenger named(String lastName, String firstName) {
        return new BookingRequest.Passenger(PassengerType.ADULT, lastName, firstName, null, null);
    }

    private Pnr pay(Pnr pnr) {
        return pay(pnr, "test-0001");
    }

    private Pnr pay(Pnr pnr, String token) {
        return tickets.pay(pnr.locator(), "KIM", pnr.total(), new TicketService.Card(token, "key-1000000" + ++keys));
    }
}

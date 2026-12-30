package study.air.agent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import study.air.agent.Conversations.Conversation;
import study.air.agent.Proposals.Action;
import study.air.agent.Proposals.Proposal;
import study.air.common.BookingException;
import study.air.fare.FareConditions;
import study.air.fare.FareItem;
import study.air.fare.Fares;
import study.air.fare.PassengerType;
import study.air.fare.Quote;
import study.air.flight.Availability;
import study.air.flight.FlightService;
import study.air.flight.LowestFares;
import study.air.flight.SeatClass;
import study.air.pnr.BookingRequest;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;
import study.air.sale.SaleService;
import study.air.ticket.RefundQuote;
import study.air.ticket.ReissueQuote;
import study.air.ticket.TicketService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

/**
 * 에이전트가 할 수 있는 일. 모델에게 보여 주는 설명은 resources/agent/tools.json에 있다.
 * 결제, 무효, 환불, 변경, 취소를 실행하는 도구는 일부러 두지 않았고, 돌려주는 값에는 승객의 이름과 연락처를 넣지 않는다.
 */
@Component
class Tools {
    /** 도구 하나를 쓴 결과. proposal은 손님 화면에만 보낸다. */
    record Result(Object value, Proposal proposal) {
    }

    /** 모델에게 보여 주는 예약. 보여 줄 것만 골라 담고, 등급과 세금의 코드는 손님이 화면에서 보는 말로 바꾼다. */
    record Booking(String locator, Pnr.Status status, Pnr.Closing closedBecause, LocalDateTime payBy, Long total, Map<String, Long> amounts,
                   List<Leg> segments, List<Pnr.Trouble> troubles, List<PassengerType> travellers, List<Paper> tickets, List<Added> extras) {
        /** 구간 하나. 결항으로 옮겨지면 앉는 등급은 달라져도 조건은 산 운임을 따른다. 둘을 다 보여 주면 모델이 헷갈리므로 산 운임만 적는다. */
        record Leg(int segmentNo, String flightNo, String aircraft, String origin, String destination, LocalDateTime departureAt, LocalDateTime arrivalAt,
                   int delayMinutes, boolean cancelled, boolean waived, LocalDateTime checkInFrom, LocalDateTime checkInUntil, String fare, int freeBagKg,
                   String refundRule, String changeRule) {
            static Leg of(Pnr.Segment s, FareConditions.Product bought) {
                return new Leg(s.segmentNo(), s.flightNo(), s.aircraft(), s.origin(), s.destination(), s.departureAt(), s.arrivalAt(), s.delayMinutes(),
                        s.cancelled(), s.waived(), s.checkInFrom(), s.checkInUntil(), bought.name(), bought.bagKg(),
                        s.waived() ? "결항이나 지연을 겪어 수수료 없이 낸 돈을 모두 돌려준다" : rule(bought.refund(), "운임을 돌려주지 않음"),
                        s.waived() ? "결항이나 지연을 겪어 앞뒤 7일 안의 편으로 한 번 수수료와 운임 차액 없이 바꿔 준다" : rule(bought.change(), "바꿀 수 없음"));
            }

            private static String rule(List<FareConditions.Line> lines, String no) {
                return lines.stream().map(l -> l.when() + " " + (!l.allowed() ? no : l.fee() == 0 ? "수수료 없음" : "수수료 %,d원".formatted(l.fee()))).collect(Collectors.joining(", "));
            }
        }

        /** 항공권 한 장. 번호는 화면에서만 보여 준다. */
        record Paper(int traveller, String status, LocalDateTime issuedAt, boolean reissued, List<Ride> coupons) {
        }

        record Ride(int segmentNo, String flightNo, String status, String seatNo) {
        }

        /** 항공권과 따로 산 위탁 수하물이나 자리. */
        record Added(int traveller, int segmentNo, Integer bagKg, String seatNo, long amount) {
        }

        static Booking of(Pnr p, FareConditions sold) {
            Map<String, String> names = new HashMap<>(Map.of(FareItem.CHANGE_FEE, "변경 수수료", FareItem.BAG, "추가 수하물", FareItem.SEAT, "사전 좌석"));
            sold.surcharges().forEach(s -> names.put(s.code(), s.name()));
            Map<String, FareConditions.Product> products = sold.products().stream().collect(Collectors.toMap(FareConditions.Product::bookingClass, s -> s));
            Map<Integer, String> bought = p.fare().stream().filter(i -> i.kind() == FareItem.Kind.FARE)
                    .collect(Collectors.toMap(FareItem::segmentNo, i -> i.code().substring(0, 1), (a, b) -> a));
            return new Booking(p.locator(), p.status(), p.cancelReason(), p.status() == Pnr.Status.HELD ? p.ticketingLimit() : null, p.total(),
                    p.fare().stream().collect(Collectors.groupingBy(i -> i.kind() == FareItem.Kind.FARE ? "운임" : names.get(i.code()), LinkedHashMap::new, Collectors.summingLong(FareItem::amount))),
                    p.segments().stream().map(s -> Leg.of(s, products.get(bought.getOrDefault(s.segmentNo(), s.bookingClass())))).toList(), p.troubles(), p.passengers().stream().map(Pnr.Passenger::type).toList(),
                    p.tickets().stream().map(t -> new Paper(t.passengerNo(), t.status(), t.issuedAt(), t.originalNo() != null,
                            t.coupons().stream().map(c -> new Ride(c.segmentNo(), c.flightNo(), c.status(), c.seatNo())).toList())).toList(),
                    p.extras().stream().map(e -> new Added(e.passengerNo(), e.segmentNo(), e.kg(), e.seatNo(), e.amount())).toList());
        }
    }

    record NearDays(String tell, List<Availability> flights, List<LowestFares.Day> nearDays) {
    }

    /** each는 유형마다 한 명이 내는 돈이다. */
    record PartyFare(long total, Map<PassengerType, Long> each, String payWithin) {
    }

    record Position(LowestFares.Day day, int rank, int comparedDays, long lowest, long middle, long highest, List<LocalDate> cheapestDays) {
    }

    /** back은 지금 없던 일로 하면 돌려받는 돈이다. 오늘 산 표에는 더 적은 환불 금액을 따로 주지 않는다. 주면 모델이 그 금액으로 답할 때가 있다. */
    record WaysBack(String tell, long back, RefundQuote refund) {
    }

    record Change(long charge, long changeFee, long seatRefund, long newTotal, boolean waived) {
    }

    private record Refused(String error, String message) {
    }

    /** 질문과 함께 보낸 노트로 모자랄 때 다시 찾는 수. 처음과 같은 수를 꺼내면 같은 노트만 돌아오므로 세 배로 찾는다. */
    private static final int LOOK_AGAIN = 18;
    private final FlightService flights;
    private final LowestFares lowest;
    private final Fares fares;
    private final PnrService pnrs;
    private final SaleService sales;
    private final TicketService tickets;
    private final Proposals proposals;
    private final Memory memory;
    private final Clock clock;

    Tools(FlightService flights, LowestFares lowest, Fares fares, PnrService pnrs, SaleService sales, TicketService tickets, Proposals proposals, Memory memory, Clock clock) {
        this.flights = flights;
        this.lowest = lowest;
        this.fares = fares;
        this.pnrs = pnrs;
        this.sales = sales;
        this.tickets = tickets;
        this.proposals = proposals;
        this.memory = memory;
        this.clock = clock;
    }

    static ArrayNode declarations(JsonMapper json) {
        try (var file = new ClassPathResource("agent/tools.json").getInputStream()) {
            return (ArrayNode) json.readTree(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 업무 규칙으로 거절된 것도 결과로 돌려준다. 모델이 까닭을 읽고 손님에게 설명하거나 다른 방법을 찾는다. */
    Result run(String name, JsonNode args, Conversation talk) {
        try {
            if (name.equals("propose")) {
                Proposal shown = propose(args, talk);
                return new Result(Map.of("shown", shown.action(), "amount", shown.amount(), "next", "손님 화면에 확인 단추가 나왔다. 아직 실행되지 않았다. 손님이 물은 것의 답부터 금액까지 이번 답에 모두 적는다."
                        + (shown.action() == Proposals.Action.CANCEL ? " 결제 전이라 오가는 돈이 없으니, 금액 대신 나간 돈이 없다고 말한다." : "")), shown);
            }
            return new Result(switch (name) {
                case "search_flights" -> search(args);
                case "quote_fare" -> quote(args);
                case "price_position" -> position(args);
                case "fare_rules" -> fares.conditions();
                case "read_booking" -> Booking.of(pnrs.retrieve(text(args, "locator"), talk.lastName(text(args, "locator"))), fares.conditions());
                case "quote_refund" -> waysBack(args, talk);
                case "quote_reissue" -> change(args, talk);
                case "hold_seats" -> hold(args, talk);
                case "look_up_rules" -> memory.find(text(args, "question"), LOOK_AGAIN);
                default -> new Refused("NO_TOOL", name + "라는 도구는 없습니다.");
            }, null);
        } catch (BookingException e) {
            return new Result(new Refused(e.code(), e.getMessage()), null);
        }
    }

    private Object search(JsonNode args) {
        String origin = text(args, "origin");
        String destination = text(args, "destination");
        LocalDate date = date(args);
        List<Availability> found = flights.search(origin, destination, date, args.path("seats").asInt(1));
        boolean open = found.stream().flatMap(f -> f.classes().stream()).anyMatch(c -> !c.waitlist() && c.sale() == null);
        if (open) {
            return found;
        }
        // 여러 명이 앉을 좌석은 모자라도 한 자리는 남은 그날을 다른 날처럼 권하지 않는다.
        List<LowestFares.Day> near = lowest.between(origin, destination, date.minusDays(3), date.plusDays(3)).stream().filter(d -> !d.date().equals(date)).toList();
        return new NearDays("이날은 바로 살 수 있는 좌석이 없다. 대기를 받는지와 함께, nearDays에서 싼 날 두세 개를 골라 날짜와 값을 알려 준다.", found, near);
    }

    private PartyFare quote(JsonNode args) {
        List<PassengerType> people = new ArrayList<>();
        people.addAll(Collections.nCopies(count(args, "adults"), PassengerType.ADULT));
        people.addAll(Collections.nCopies(count(args, "children"), PassengerType.CHILD));
        people.addAll(Collections.nCopies(count(args, "infants"), PassengerType.HELD_INFANT));
        Quote quote = fares.quote(people, segments(args).stream().map(BookingRequest.Segment::seat).toList());
        Map<PassengerType, Long> each = new LinkedHashMap<>();
        for (PassengerType type : people) {
            int first = people.indexOf(type) + 1;
            each.put(type, quote.items().stream().filter(i -> i.passengerNo() == first).mapToLong(FareItem::amount).sum());
        }
        int minutes = quote.ticketingMinutes();   // 숫자만 주면 "출발 10분 전까지"라고 잘못 읽는 일이 있다
        return new PartyFare(quote.total(), each, "좌석을 잡은 때부터 " + (minutes < 60 ? minutes + "분" : minutes / 60 + "시간") + " 안");
    }

    /** 등급마다 조건이 다르므로 같은 등급끼리만 견준다. */
    private Position position(JsonNode args) {
        LocalDate date = date(args);
        String wanted = args.path("bookingClass").asString("");
        List<LowestFares.Day> days = lowest.between(text(args, "origin"), text(args, "destination"), date.minusDays(14), date.plusDays(14));
        LowestFares.Day day = days.stream().filter(d -> d.date().equals(date) && (wanted.isEmpty() || d.bookingClass().equals(wanted))).findFirst()
                .orElseThrow(() -> BookingException.notFound("SOLD_OUT_DAY", "그날은 살 수 있는 좌석이 없습니다."));
        List<LowestFares.Day> same = days.stream().filter(d -> d.bookingClass().equals(day.bookingClass())).toList();
        List<Long> prices = same.stream().map(LowestFares.Day::total).sorted().toList();
        return new Position(day, prices.indexOf(day.total()) + 1, prices.size(), prices.getFirst(), prices.get(prices.size() / 2), prices.getLast(),
                same.stream().filter(d -> d.total() == prices.getFirst()).map(LowestFares.Day::date).toList());
    }

    private WaysBack waysBack(JsonNode args, Conversation talk) {
        String locator = text(args, "locator");
        String lastName = talk.lastName(locator);
        try {
            long all = tickets.voidQuote(locator, lastName);
            RefundQuote later = tickets.refundQuote(locator, lastName, LocalDate.now(clock).plusDays(1).atStartOfDay());
            return new WaysBack("오늘 발권한 표라 오늘 없던 일로 하면 무효가 되어 낸 돈 %,d원을 모두 돌려받는다. 얼마를 돌려받는지 물으면 이 금액부터 답한다. 내일부터는 무효가 안 되고, 내일 환불하면 %s 손님이 해 달라고 했으면 VOID로 propose를 부른다."
                    .formatted(all, later.waived() ? "결항이나 지연 때문이라 역시 모두 돌려받는다." : "%,d원을 떼고 %,d원을 돌려받는다.".formatted(all - later.total(), later.total())), all, null);
        } catch (BookingException e) {
            RefundQuote refund = tickets.refundQuote(locator, lastName);
            return new WaysBack("%s 그래서 무효는 안 되고, 환불하면 %,d원을 돌려받는다.%s 손님이 해 달라고 했으면 REFUND로 propose를 부른다.".formatted(e.getMessage(), refund.total(),
                    refund.waived() ? " 결항이나 지연 때문이라 수수료 없이 모두 돌려주는 값이다." : ""), refund.total(), refund);
        }
    }

    private Change change(JsonNode args, Conversation talk) {
        String locator = text(args, "locator");
        ReissueQuote quote = tickets.reissueQuote(locator, talk.lastName(locator), args.path("segmentNo").asInt(0), seat(args));
        return new Change(quote.charge(), quote.changeFee(), quote.seatRefund(), quote.newTotal(), quote.waived());
    }

    private Booking hold(JsonNode args, Conversation talk) {
        Conversations.Travellers who = talk.travellers();
        if (who == null) {
            throw BookingException.invalid("NEED_TRAVELLERS", "손님이 화면의 탈 사람 칸을 먼저 채워야 합니다.");
        }
        Pnr held = sales.book(new BookingRequest(segments(args), who.passengers(), who.contactPhone(), args.path("expectedTotal").asLong(0),
                args.path("waitlist").asBoolean(false)), null);
        talk.bookings().put(held.locator(), held.passengers().getFirst().lastName());
        return Booking.of(held, fares.conditions());
    }

    private Proposal propose(JsonNode args, Conversation talk) {
        Action action;
        try {
            action = Action.valueOf(text(args, "action"));
        } catch (IllegalArgumentException e) {
            throw BookingException.invalid("ARGUMENT", "제안할 수 없는 일입니다.");
        }
        boolean change = action == Action.REISSUE;
        return proposals.propose(talk, action, text(args, "locator"), change ? args.path("segmentNo").asInt(0) : null, change ? seat(args) : null);
    }

    // ---------- 모델이 적은 값 읽기. 번호 자리에 편명을 적기도 하므로, 읽지 못한 번호는 0으로 보고 없는 편이라고 답한다 ----------

    private static String text(JsonNode args, String name) {
        String value = args.path(name).asString("").trim();
        if (value.isEmpty()) {
            throw BookingException.invalid("ARGUMENT", name + " 값이 필요합니다.");
        }
        return value;
    }

    private static int count(JsonNode args, String name) {
        return Math.clamp(args.path(name).asInt(0), 0, FlightService.MAX_SEATS);
    }

    private static LocalDate date(JsonNode args) {
        try {
            return LocalDate.parse(text(args, "date"));
        } catch (DateTimeParseException e) {
            throw BookingException.invalid("ARGUMENT", "날짜는 2027-01-05처럼 적습니다.");
        }
    }

    private static SeatClass seat(JsonNode args) {
        return new SeatClass(args.path("flightId").asLong(0), text(args, "bookingClass"));
    }

    /** 두 사람이 탄다고 같은 구간을 두 번 적는 모델이 있다. 사람 수는 따로 세므로 같은 구간은 하나로 본다. */
    private static List<BookingRequest.Segment> segments(JsonNode args) {
        List<BookingRequest.Segment> segments = args.path("segments").valueStream()
                .map(s -> new BookingRequest.Segment(s.path("flightId").asLong(0), text(s, "bookingClass"))).distinct().toList();
        if (segments.isEmpty()) {
            throw BookingException.invalid("ARGUMENT", "탈 편을 골라야 합니다.");
        }
        return segments;
    }
}

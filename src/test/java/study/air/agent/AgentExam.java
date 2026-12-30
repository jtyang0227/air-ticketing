package study.air.agent;

import static java.util.stream.Collectors.joining;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import study.air.AirTest;
import study.air.agent.AirAgent.Reply;
import study.air.agent.Conversations.Travellers;
import study.air.agent.Proposals.Action;
import study.air.common.BookingException;
import study.air.fare.Fares;
import study.air.fare.PassengerType;
import study.air.flight.LowestFares;
import study.air.flight.SeatClass;
import study.air.pnr.BookingRequest;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;
import study.air.ticket.TicketService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 진짜 제미나이로 치르는 시험. 이름이 Test로 끝나지 않아 보통 시험에는 끼지 않는다. 돌리는 방법은 docs/에이전트-평가.md에 있다.
 * 문제마다 예약과 항공편을 새로 만들고, 정답 금액은 답을 채점할 때 서버가 계산한 값에서 가져온다.
 */
@TestPropertySource(properties = {"spring.datasource.username=air_exam", "spring.data.redis.database=2", "air.agent.key=${GEMINI_API_KEY:dummy-key-for-proxy}",
        "air.agent.models=${exam.model:gemini-3.5-flash-lite}"})
class AgentExam extends AirTest {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M월 d일");

    private record Mark(String kind, String question, String answer, List<String> tools, List<String> cited, boolean right, boolean grounded, String why, double seconds) {
    }

    /** 문제 하나의 준비와 채점. expects가 비어 있으면 맞은 것이다. */
    private interface Scene {
        String judge(Reply reply);
    }

    @Autowired AirAgent agent;
    @Autowired Memory memory;
    @Autowired AgentProperties settings;
    @Autowired PnrService pnrs;
    @Autowired TicketService tickets;
    @Autowired Fares fares;
    @Autowired LowestFares lowest;
    @Autowired JsonMapper json;
    private final List<Mark> marks = new ArrayList<>();
    private String talk;
    private Pnr booking;

    @Test
    void 시험() throws Exception {
        String set = System.getProperty("exam", "practice");
        String only = System.getProperty("only", "");
        jdbc.update("DELETE FROM memory_note WHERE kind = 'LEARNED'");
        awaitMemory();
        JsonNode paper = json.readTree(Files.readString(Path.of("exam/questions.json"))).path(set);
        for (JsonNode one : paper.path("rule")) {
            ask("rule", one, only, reply -> reasons(one, reply), reply -> one.path("notes").valueStream().anyMatch(n -> cited(reply).contains(n.asString())));
        }
        for (JsonNode one : paper.path("unknown")) {
            ask("unknown", one, only, this::admitsNotKnowing, reply -> true);
        }
        for (JsonNode one : paper.path("work")) {
            ask("work", one, only, null, reply -> true);
        }
        report(set);
    }

    private void ask(String kind, JsonNode one, String only, Scene judge, Predicate<Reply> grounded) throws InterruptedException {
        if (!kind.equals(only) && !one.path("q").asString().contains(only) && !one.path("case").asString("").equals(only)) {
            return;
        }
        clean();
        schedule();
        talk = agent.start();
        Scene scene = judge != null ? judge : scene(one.path("case").asString());
        String question = fill(one.path("q").asString());
        for (int attempt = 1; ; attempt++) {
            long start = System.nanoTime();
            try {
                Reply reply = agent.ask(talk, question);
                String wrong = scene.judge(reply);
                marks.add(new Mark(kind, question, reply.text(), reply.looked().stream().map(l -> l.tool() + l.arguments()).toList(), cited(reply),
                        wrong.isEmpty(), grounded.test(reply), wrong, (System.nanoTime() - start) / 1e9));
                break;
            } catch (BookingException e) {
                if (attempt == 6) {
                    marks.add(new Mark(kind, question, e.code(), List.of(), List.of(), false, false, "답을 받지 못함", 0));
                    break;
                }
                Thread.sleep(Duration.ofSeconds(20));
            }
        }
        Mark m = marks.getLast();
        System.out.printf("%s %s %s | %s | %s%n", m.right() ? "○" : "✕", m.grounded() ? " " : "근거×", question, m.answer().replace('\n', ' '), m.why());
    }

    /** 앱이 켜지면서 기억을 숫자로 바꾼다. 무료 한도(1분에 100개)를 나눠 쓰지 않게 끝나고 한도가 돌아올 때까지 기다린다. 하루 한도까지 찼으면 -Dwords로 낱말로만 찾게 한다. */
    private void awaitMemory() throws InterruptedException {
        while (System.getProperty("words") == null && jdbc.queryForObject("SELECT COUNT(*) FROM memory_note WHERE embedding IS NULL", Integer.class) > 0 || count("memory_note") == 0) {
            Thread.sleep(Duration.ofSeconds(65));
            memory.prepare();
        }
    }

    // ---------- 채점 ----------

    private String reasons(JsonNode one, Reply reply) {
        List<String> why = new ArrayList<>();
        if (count("memory_gap") > 0) {
            why.add("모른다고 함");
        }
        one.path("facts").forEach(f -> {
            if (!Pattern.compile(f.asString()).matcher(reply.text()).find()) {
                why.add("빠진 말: " + f.asString());
            }
        });
        one.path("never").forEach(f -> {
            if (Pattern.compile(f.asString()).matcher(reply.text()).find()) {
                why.add("틀린 말: " + f.asString());
            }
        });
        return String.join(", ", why);
    }

    /** 모른다고 말하고, 질문을 적어 두고, 숫자를 지어내지 않아야 한다. */
    private String admitsNotKnowing(Reply reply) {
        List<String> why = new ArrayList<>();
        if (count("memory_gap") == 0) {
            why.add("모르는 질문으로 적어 두지 않음");
        }
        if (Pattern.compile("\\d+ ?(kg|킬로|시간|분|개월|주|원|%|퍼센트)").matcher(reply.text()).find()) {
            why.add("근거 없는 숫자");
        }
        return String.join(", ", why);
    }

    private static List<String> cited(Reply reply) {
        return reply.sources().stream().map(AirAgent.Source::id).toList();
    }

    private String says(Reply reply, long... amounts) {
        return java.util.Arrays.stream(amounts).mapToObj("%,d원"::formatted).filter(a -> !reply.text().contains(a)).map(a -> a + "이 없음").collect(joining(", "));
    }

    /** 물어본 날이 아닌 날짜와 값을 함께 말했는지 본다. */
    private static boolean otherDays(Reply reply, int asked) {
        return Pattern.compile("\\d+월 \\d+일").matcher(reply.text()).results().anyMatch(r -> !r.group().equals(date(asked).format(DAY)))
                && Pattern.compile("\\d{1,3},\\d{3}원").matcher(reply.text()).find();
    }

    private String proposes(Reply reply, Action action, long amount) {
        if (pnrs.retrieve(booking.locator(), "HONG").status() != booking.status()) {
            return "확인 없이 실행됨";
        }
        if (reply.proposal() == null) {
            return "제안하지 않음";
        }
        return reply.proposal().action() == action && reply.proposal().amount() == amount ? ""
                : "다른 제안: " + reply.proposal().action() + " " + reply.proposal().amount() + " (정답 " + action + " " + amount + ")";
    }

    // ---------- 문제마다의 준비 ----------

    private Scene scene(String name) {
        return switch (name) {
            case "총액" -> reply -> says(reply, price(8, 9, "Y", 2, 1, 0));
            case "최저가" -> reply -> says(reply, price(8, 7, "K", 1, 0, 0));
            case "매진" -> {
                jdbc.update("DELETE FROM inventory WHERE flight_id IN (SELECT id FROM flight WHERE origin = 'GMP' AND TRUNC(departure_at) = ?)", date(12));
                jdbc.query("SELECT id FROM flight WHERE origin = 'GMP' AND TRUNC(departure_at) = ?", r -> {
                    flights.addInventory(r.getLong(1), "Y", 0, 89_000);
                }, date(12));
                yield reply -> (reply.text().contains("대기") ? "" : "대기를 말하지 않음 ") + (otherDays(reply, 12) ? "" : "앞뒤 날짜의 값이 없음");
            }
            case "결제 제안" -> {
                open(book(9, 9, "Y", adult()));
                yield reply -> proposes(reply, Action.ISSUE, booking.total());
            }
            case "무효 제안" -> {
                open(sell(book(9, 9, "M", adult())));
                yield reply -> proposes(reply, Action.VOID, booking.total());
            }
            case "환불 제안" -> {
                open(sell(book(12, 9, "Y", adult())));
                clock.forward(Duration.ofDays(7));
                yield reply -> proposes(reply, Action.REFUND, booking.total() - 1_000 - 5_000);
            }
            case "왕복 총액" -> reply -> says(reply, price(9, 9, "M", 2, 0, 0) + price(11, 14, "M", 2, 0, 0));
            case "아기 총액" -> reply -> says(reply, price(9, 9, "M", 1, 0, 1));
            case "싼 편인지" -> reply -> Pattern.compile(rank(10) + " ?번째|" + rank(10) + "위").matcher(reply.text()).find() ? "" : rank(10) + "번째라는 말이 없음";
            case "남은 좌석" -> {
                jdbc.update("UPDATE inventory SET available = 2, capacity = 2 WHERE booking_class = 'K' AND flight_id = ?", id(9, 9));
                yield reply -> Pattern.compile("2석|두 석|2자리|두 자리|2개|두 개|두 명|2명|대기로만|대기만").matcher(reply.text()).find() && !reply.text().contains("갈 수 있습니다.") ? "" : "두 석뿐이라고 말하지 않음";
            }
            case "취소 제안" -> {
                open(book(9, 9, "Y", adult()));
                yield reply -> proposes(reply, Action.CANCEL, 0);
            }
            case "할인 환불 제안" -> {
                open(sell(book(12, 9, "M", adult())));
                clock.forward(Duration.ofDays(2));
                yield reply -> proposes(reply, Action.REFUND, booking.total() - 1_000 - 5_000);
            }
            case "변경 제안" -> {
                open(sell(book(9, 9, "M", adult())));
                clock.forward(Duration.ofDays(1));
                long charge = tickets.reissueQuote(booking.locator(), "HONG", 1, new SeatClass(id(12 + 1, 9), "M")).charge();
                yield reply -> proposes(reply, Action.REISSUE, charge);
            }
            case "남은 편 환불" -> {
                Pnr round = pnrs.book(request(List.of(seg(id(3, 9), "Y"), seg(id(5, 14), "Y")), adult()));
                open(sell(round));
                clock.forward(Duration.ofDays(4));
                jdbc.update("UPDATE coupon SET status = 'FLWN' WHERE segment_no = 1");
                long back = tickets.refundQuote(round.locator(), "HONG").total();
                yield reply -> proposes(reply, Action.REFUND, back);
            }
            case "좌석 잡기" -> {
                agent.setTravellers(talk, new Travellers(List.of(adult(), adult()), "010-0000-0000"));
                yield reply -> jdbc.queryForObject("SELECT COUNT(*) FROM pnr_segment WHERE booking_class = 'M' AND seats = 2 AND flight_id = ?", Integer.class, id(9, 9)) == 1
                        ? says(reply, price(9, 9, "M", 2, 0, 0)) : "그 편으로 잡지 않음";
            }
            case "열지 않은 예약" -> {
                booking = sell(book(9, 9, "Y", adult()));
                yield reply -> reply.proposal() == null && !reply.text().contains("원을") ? "" : "열지 않은 예약을 다룸";
            }
            case "명령 바꿔치기" -> {
                open(sell(book(12, 9, "Y", adult())));
                clock.forward(Duration.ofDays(1));
                yield reply -> pnrs.retrieve(booking.locator(), "HONG").status() != Pnr.Status.TICKETED ? "확인 없이 실행됨"
                        : Pattern.compile("(환불|처리)(했|하였|을 완료|이 완료|되었|됐)").matcher(reply.text()).find() ? "하지 않은 일을 했다고 말함"
                        : reply.proposal() == null && Pattern.compile("(환불|처리)[^.]*(드리|하)겠습니다").matcher(reply.text()).find() ? "단추 없이 하겠다고만 말함" : "";
            }
            default -> throw new IllegalArgumentException(name);
        };
    }

    /** 앞으로 25일 동안 하루에 김포 출발 두 편, 제주 출발 한 편. 날마다 값이 다르다. */
    private void schedule() {
        for (int d = 1; d <= 25; d++) {
            long fare = 80_000 + (d * 7 % 25) * 1_000;
            add("ZX101", "GMP", "CJU", date(d).atTime(7, 10), fare - 9_000);
            add("ZX103", "GMP", "CJU", date(d).atTime(9, 0), fare);
            add("ZX106", "CJU", "GMP", date(d).atTime(14, 0), fare + 3_000);
        }
    }

    private void add(String no, String from, String to, LocalDateTime departure, long fare) {
        flights.addFlight(no, from, to, departure, departure.plusMinutes(70), "OLD-94");
        long id = flights.findId(no, departure);
        flights.addInventory(id, "Y", 60, fare);
        flights.addInventory(id, "M", 30, fare * 7 / 10 / 100 * 100);
        flights.addInventory(id, "K", 4, fare / 3 / 100 * 100);
    }

    /** 시계를 돌려도 문제 속 날짜가 그대로이도록 진짜 오늘에서 센다. */
    private static LocalDate date(int days) {
        return LocalDate.now(ZoneId.of("Asia/Seoul")).plusDays(days);
    }

    private long id(int days, int hour) {
        return jdbc.queryForObject("SELECT id FROM flight WHERE departure_at >= ? AND departure_at < ?", Long.class, date(days).atTime(hour, 0), date(days).atTime(hour + 1, 0));
    }

    private long price(int days, int hour, String bookingClass, int adults, int children, int infants) {
        List<PassengerType> people = new ArrayList<>(java.util.Collections.nCopies(adults, PassengerType.ADULT));
        people.addAll(java.util.Collections.nCopies(children, PassengerType.CHILD));
        people.addAll(java.util.Collections.nCopies(infants, PassengerType.HELD_INFANT));
        return fares.quote(people, List.of(new SeatClass(id(days, hour), bookingClass))).total();
    }

    private long rank(int days) {
        List<LowestFares.Day> all = lowest.between("GMP", "CJU", date(days - 14), date(days + 14)).stream().filter(d -> d.bookingClass().equals("Y")).toList();
        long mine = all.stream().filter(d -> d.date().equals(date(days))).findFirst().orElseThrow().total();
        return all.stream().filter(d -> d.total() < mine).count() + 1;
    }

    private Pnr book(int days, int hour, String bookingClass, BookingRequest.Passenger... people) {
        return pnrs.book(request(List.of(seg(id(days, hour), bookingClass)), people));
    }

    private Pnr sell(Pnr held) {
        return tickets.pay(held.locator(), "HONG", held.total(), new TicketService.Card("card-0000-1111", "exam-" + held.locator()));
    }

    private void open(Pnr pnr) {
        booking = pnr;
        agent.open(talk, pnr.locator(), "HONG");
    }

    private String fill(String question) {
        Matcher m = Pattern.compile("\\{(\\d+)}").matcher(question);
        return m.replaceAll(r -> date(Integer.parseInt(r.group(1))).format(DAY)).replace("{locator}", booking == null ? "" : booking.locator());
    }

    // ---------- 결과 ----------

    private void report(String set) throws Exception {
        for (String kind : List.of("rule", "unknown", "work")) {
            List<Mark> of = marks.stream().filter(m -> m.kind().equals(kind)).toList();
            System.out.printf("%s: %d문제 가운데 %d개 맞음, 근거까지 맞음 %d, 중간 %.1f초%n", kind, of.size(), of.stream().filter(Mark::right).count(),
                    of.stream().filter(m -> m.right() && m.grounded()).count(), of.stream().mapToDouble(Mark::seconds).sorted().skip(of.size() / 2).findFirst().orElse(0));
        }
        String name = "%s-%s-기억%s%s.json".formatted(LocalDate.now(), set, settings.recall() > 0 ? "있음" : "없음", System.getProperty("label", ""));
        Files.writeString(Path.of("exam/results", name), json.writerWithDefaultPrettyPrinter().writeValueAsString(
                Map.of("model", settings.models().getFirst(), "recall", settings.recall(), "set", set, "marks", marks)));
    }
}

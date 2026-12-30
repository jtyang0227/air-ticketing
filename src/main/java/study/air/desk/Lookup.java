package study.air.desk;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import study.air.common.BookingException;
import study.air.fare.PassengerType;
import study.air.pnr.Pnr;
import study.air.pnr.PnrMapper;
import study.air.pnr.PnrService;
import study.air.staff.Mask;

/** 직원이 예약을 찾는다. 손님은 예약번호를 모른 채 전화하는 일이 많아서 이름, 연락처, 항공권 번호로도 찾게 한다. */
@Service
class Lookup {
    /** name은 첫 번째 승객이고, people에는 유아도 센다. 이름과 연락처는 가려서 준다. */
    record Found(String locator, Pnr.Status status, String name, int people, String phone, List<Leg> legs) {
    }

    record Leg(String flightNo, String origin, String destination, LocalDateTime departureAt, int delayMinutes, boolean cancelled) {
    }

    /** more가 참이면 더 있는데 MOST건까지만 준 것이다. */
    record Result(List<Found> found, boolean more) {
    }

    record Detail(Pnr pnr, List<History.Event> history) {
    }

    /** 승객 명단의 한 사람. boughtSeat은 미리 산 자리, seatNo는 탑승 수속을 하고 받은 자리, bagKg는 산 것까지 더해 부칠 수 있는 짐의 무게다. */
    record Boarder(String locator, Pnr.Status status, PassengerType type, String name, String bookingClass, String boughtSeat, String seatNo, boolean boarded,
                   int bagKg, String phone) {
        Boarder masked() {
            return new Boarder(locator, status, type, Mask.name(name), bookingClass, boughtSeat, seatNo, boarded, bagKg, Mask.phone(phone));
        }
    }

    private static final int MOST = 50;

    private final DeskMapper desk;
    private final PnrMapper pnrs;
    private final PnrService service;

    Lookup(DeskMapper desk, PnrMapper pnrs, PnrService service) {
        this.desk = desk;
        this.pnrs = pnrs;
        this.service = service;
    }

    /**
     * 적은 글의 모양을 보고 무엇인지 알아낸다. 번호 하나로 정해지는 것(예약번호, 항공권 번호, 전체 연락처)은 모든 날에서,
     * 흔한 것(이름, 연락처 끝 네 자리)은 고른 날에 떠나는 편에서만 찾는다.
     */
    @Transactional(readOnly = true)
    public Result find(String words, LocalDate day) {
        String q = words.trim().toUpperCase().replaceAll("\\s+", " ");
        String digits = q.replaceAll("[- ]", "");
        if (q.matches("[A-Z0-9]{6}")) {
            Pnr.Row row = pnrs.find(q);
            if (row != null) {
                return result(List.of(row.id()));   // 여섯 글자 이름일 수도 있으므로, 없으면 아래에서 이름으로 찾는다
            }
        }
        if (digits.matches("\\d{13}")) {
            Long id = desk.byTicket(digits);
            return result(id == null ? List.of() : List.of(id));
        }
        if (digits.matches("\\+?\\d{8,20}")) {
            return result(desk.byPhone(digits, MOST + 1));
        }
        if (digits.matches("\\d{4}")) {
            return result(desk.onDay(day.atStartOfDay(), day.plusDays(1).atStartOfDay(), digits, null, MOST + 1));
        }
        if (q.matches("[A-Z]+( [A-Z]+)*")) {
            return result(desk.onDay(day.atStartOfDay(), day.plusDays(1).atStartOfDay(), null, q, MOST + 1));
        }
        throw BookingException.invalid("LOOKUP", "예약번호 여섯 자리, 항공권 번호 열세 자리, 연락처, 영문 이름 가운데 하나를 적어 주세요.");
    }

    private Result result(List<Long> ids) {
        if (ids.isEmpty()) {
            return new Result(List.of(), false);
        }
        Map<String, Found> found = new LinkedHashMap<>();
        for (DeskMapper.Row r : desk.rows(ids.subList(0, Math.min(ids.size(), MOST)))) {
            found.computeIfAbsent(r.locator(), locator -> new Found(locator, r.status(), Mask.name(r.name()), r.people(), Mask.phone(r.phone()), new ArrayList<>()))
                    .legs().add(new Leg(r.flightNo(), r.origin(), r.destination(), r.departureAt(), r.delayMinutes(), r.cancelled()));
        }
        return new Result(List.copyOf(found.values()), ids.size() > MOST);
    }

    /** 직원은 이름을 확인하지 않고 열고, 가리지 않은 이름과 연락처를 본다. 그래서 상담을 맡은 직원에게만 열고 열 때마다 기록한다. */
    @Transactional(readOnly = true)
    public Detail open(String locator) {
        Pnr.Row row = pnrs.find(locator.toUpperCase());
        if (row == null) {
            throw BookingException.notFound("PNR_NOT_FOUND", "그런 예약번호가 없습니다.");
        }
        return new Detail(service.view(row.id()), History.of(desk.traces(row.id())));
    }

    /** 이 편에 타거나 기다리는 사람을 이름 순서로. 취소한 예약은 뺀다. */
    @Transactional(readOnly = true)
    public List<Boarder> boarders(long flightId) {
        return desk.boarders(flightId).stream().map(Boarder::masked).toList();
    }
}

package study.air.desk;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.common.BookingException;
import study.air.flight.Flight;
import study.air.flight.FlightMapper;
import study.air.flight.FlightService;
import study.air.flight.SeatClass;
import study.air.pnr.Waitlist;
import study.air.sale.Sale;
import study.air.sale.SaleBoard;
import study.air.sale.SaleMapper;
import study.air.sale.SaleService;

/** 직원이 특가를 열고 닫는다. 비행기 좌석은 늘지 않으므로, 특가로 팔 좌석은 같은 비행기의 다른 등급에서 옮겨 온다. */
@Service
class SalePlan {
    /** 특가를 걸 만한 편. left는 모든 등급의 빈 좌석, onSale은 이미 걸려 있는 특가의 이름이다. */
    record Candidate(long flightId, String flightNo, LocalDateTime departureAt, int left, String onSale) {
    }

    /** sold는 특가를 여는 동안 나간 좌석이고, left는 지금 남은 좌석이다. */
    record Row(long id, String name, LocalDateTime opensAt, LocalDateTime closesAt, int admitLimit, int flights, int sold, int left) {
    }

    /** seats는 편마다 특가로 팔 좌석 수, amount는 그 좌석의 어른 운임이다. */
    record Wish(String name, LocalDateTime opensAt, LocalDateTime closesAt, int admitLimit, int seats, long amount, List<Long> flightIds) {
    }

    private static final int MOST = 30;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("M월 d일 HH:mm");

    private final DeskMapper desk;
    private final SeatControl control;
    private final SaleService sales;
    private final SaleMapper saleRows;
    private final FlightMapper flights;
    private final Waitlist waitlist;
    private final TransactionTemplate tx;
    private final Clock clock;

    SalePlan(DeskMapper desk, SeatControl control, SaleService sales, SaleMapper saleRows, FlightMapper flights, Waitlist waitlist, TransactionTemplate tx, Clock clock) {
        this.desk = desk;
        this.control = control;
        this.sales = sales;
        this.saleRows = saleRows;
        this.flights = flights;
        this.waitlist = waitlist;
        this.tx = tx;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<Candidate> candidates(String origin, String destination, LocalDate from, LocalDate to) {
        return desk.candidates(origin, destination, from.atStartOfDay(), to.plusDays(1).atStartOfDay(), LocalDateTime.now(clock));
    }

    @Transactional(readOnly = true)
    public List<Row> list() {
        return desk.sales(MOST);
    }

    /** 고른 편 가운데 하나라도 안 되면 아무것도 열지 않는다. */
    public long open(Wish wish) {
        long id = tx.execute(s -> openAll(wish));
        sales.forgetSeats();
        return id;
    }

    private long openAll(Wish wish) {
        LocalDateTime now = LocalDateTime.now(clock);
        if (!wish.opensAt().isAfter(now)) {
            throw BookingException.invalid("SALE_PERIOD", "여는 시각은 지금보다 뒤여야 합니다.");
        }
        if (!wish.closesAt().isAfter(wish.opensAt())) {
            throw BookingException.invalid("SALE_PERIOD", "닫는 시각은 여는 시각보다 뒤여야 합니다.");
        }
        SeatControl.checkAmount(wish.amount());
        // 여러 편을 잠글 때는 예약과 마찬가지로 번호가 작은 편부터 잠근다. 순서가 엇갈리면 서로를 기다리며 멈춘다.
        List<Flight> chosen = wish.flightIds().stream().distinct().sorted().map(control::requireOpen).toList();
        for (Flight f : chosen) {
            if (f.departureAt().minus(FlightService.SALES_CLOSE).isBefore(wish.closesAt())) {
                throw BookingException.conflict("SALE_TOO_LATE", name(f) + "은 특가를 닫기 전에 판매가 끝납니다.");
            }
            flights.lockSeats(f.id(), null, 0);
        }
        List<Long> taken = desk.onSale(chosen.stream().map(Flight::id).toList(), SaleService.SEAT_CLASS, now);
        chosen.stream().filter(f -> taken.contains(f.id())).findFirst().ifPresent(f -> {
            throw BookingException.conflict("ALREADY_ON_SALE", name(f) + "은 이미 다른 특가에 걸려 있습니다.");
        });
        chosen.forEach(f -> setAside(f, wish.seats(), wish.amount()));
        return sales.create(wish.name().trim(), wish.opensAt(), wish.closesAt(), wish.admitLimit(), SaleService.SEAT_CLASS, chosen.stream().map(Flight::id).toList());
    }

    /** 특가 등급에 팔 좌석이 꼭 이만큼 남게 한다. 모자라면 좌석이 가장 많은 일반 등급부터 빈 좌석을 옮겨 오고, 남으면 일반 등급으로 돌려놓는다. */
    private void setAside(Flight flight, int seats, long amount) {
        List<FlightSheet.Line> classes = desk.classes(flight.id());
        FlightSheet.Line sale = classes.stream().filter(SalePlan::forSale).findFirst()
                .orElseThrow(() -> BookingException.conflict("NO_SALE_CLASS", name(flight) + "에는 특가 등급이 없습니다."));
        int more = seats - sale.left();
        for (FlightSheet.Line line : classes) {
            int part = Math.min(more, line.left());
            if (!forSale(line) && part != 0) {
                desk.setClass(flight.id(), line.bookingClass(), line.capacity() - part, line.amount());
                more -= part;
                if (part < 0) {
                    waitlist.offer(new SeatClass(flight.id(), line.bookingClass()));
                }
            }
        }
        if (more != 0) {
            throw BookingException.conflict("NOT_ENOUGH_SEATS", name(flight) + "에는 빈 좌석이 " + classes.stream().mapToInt(FlightSheet.Line::left).sum() + "석뿐입니다.");
        }
        desk.setClass(flight.id(), SaleService.SEAT_CLASS, sale.capacity() + seats - sale.left(), amount);
        waitlist.offer(new SeatClass(flight.id(), SaleService.SEAT_CLASS));
    }

    /** 남은 특가 좌석을 일반 등급으로 돌려놓고 지금 닫는다. 아직 열지 않았으면 판 것도 없으므로 없던 일로 한다. */
    public void close(long saleId) {
        tx.executeWithoutResult(s -> closeNow(saleId));
        sales.forgetSeats();
    }

    private void closeNow(long saleId) {
        LocalDateTime now = LocalDateTime.now(clock);
        Sale sale = saleRows.find(saleId);
        if (sale == null) {
            throw BookingException.notFound("SALE_NOT_FOUND", "특가를 찾을 수 없습니다.");
        }
        if (!now.isBefore(sale.closesAt())) {
            throw BookingException.conflict("SALE_CLOSED", "이미 끝난 특가입니다.");
        }
        saleRows.items(saleId).stream().map(SaleBoard.Item::flightId).sorted().forEach(this::takeBack);
        if (now.isBefore(sale.opensAt())) {
            desk.dropSaleItems(saleId);
            desk.dropSale(saleId);
        } else {
            desk.closeSale(saleId, now.withNano(0));   // 초를 올려 적으면 닫은 뒤에도 잠깐 열려 있게 된다
        }
    }

    private void takeBack(long flightId) {
        flights.lockSeats(flightId, null, 0);
        List<FlightSheet.Line> classes = desk.classes(flightId);
        FlightSheet.Line sale = classes.stream().filter(SalePlan::forSale).findFirst().orElseThrow();
        FlightSheet.Line back = classes.getFirst();
        if (sale.left() > 0 && !forSale(back)) {
            desk.setClass(flightId, sale.bookingClass(), sale.capacity() - sale.left(), sale.amount());
            desk.setClass(flightId, back.bookingClass(), back.capacity() + sale.left(), back.amount());
            waitlist.offer(new SeatClass(flightId, back.bookingClass()));
        }
    }

    private static boolean forSale(FlightSheet.Line line) {
        return line.bookingClass().equals(SaleService.SEAT_CLASS);
    }

    private static String name(Flight f) {
        return f.departureAt().format(TIME) + " " + f.flightNo() + "편";
    }
}

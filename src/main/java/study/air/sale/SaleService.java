package study.air.sale;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import study.air.common.BookingException;
import study.air.common.NewId;
import study.air.common.Shared;
import study.air.flight.SeatClass;
import study.air.pnr.BookingRequest;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;

@Service
public class SaleService {
    private static final DateTimeFormatter OPENS = DateTimeFormatter.ofPattern("M월 d일 HH:mm");

    private final SaleMapper sales;
    private final WaitingLine line;
    private final SaleProperties settings;
    private final PnrService pnrs;
    private final Clock clock;
    /** 몇 명이 몰려도 특가 하나의 남은 좌석은 서버마다 1초에 한 번만 DB에서 읽는다. */
    private final Map<Long, Shared<SaleBoard>> boards = new ConcurrentHashMap<>();
    private volatile Shared<Map<SeatClass, Sale>> seatsOnSale;

    public SaleService(SaleMapper sales, WaitingLine line, SaleProperties settings, PnrService pnrs, Clock clock) {
        this.sales = sales;
        this.line = line;
        this.settings = settings;
        this.pnrs = pnrs;
        this.clock = clock;
        forgetSeats();
    }

    public List<Sale> notClosed() {
        return seatsOnSale.get().values().stream().distinct()
                .sorted(java.util.Comparator.comparing(Sale::opensAt).thenComparing(Sale::id)).toList();
    }

    public SaleBoard board(long saleId) {
        try {
            return boards.computeIfAbsent(saleId, id -> new Shared<>(Duration.ofSeconds(1), () -> read(id))).get();
        } catch (BookingException e) {
            boards.remove(saleId);   // 없는 번호로 자꾸 물어도 메모리에 쌓이지 않게 한다
            throw e;
        }
    }

    public Place enter(long saleId) {
        SaleBoard board = open(saleId);
        return board.soldOut() ? Place.of(null, Place.Status.SOLD_OUT, 0) : line.enter(board.sale());
    }

    public Place look(long saleId, String token) {
        SaleBoard board = open(saleId);
        return board.soldOut() ? Place.of(token, Place.Status.SOLD_OUT, 0) : line.look(board.sale(), token);
    }

    /** 특가 좌석은 입장한 사람만 예약한다. 다른 좌석과, 특가가 끝나고 남은 좌석은 줄 없이 예약한다. */
    public Pnr book(BookingRequest request, String token) {
        Map<SeatClass, Sale> onSale = seatsOnSale.get();
        LocalDateTime now = LocalDateTime.now(clock);
        List<Sale> wanted = request.segments().stream().map(s -> onSale.get(s.seat()))
                .filter(s -> s != null && now.isBefore(s.closesAt())).distinct().toList();
        if (wanted.isEmpty()) {
            return pnrs.book(request);
        }
        // 한쪽 줄만 서고 다른 특가의 좌석까지 가져가지 못하게 한다.
        if (wanted.size() > 1) {
            throw BookingException.invalid("ONE_SALE", "서로 다른 특가는 한 번에 예약할 수 없습니다. 하나씩 나누어 예약해 주세요.");
        }
        Sale sale = wanted.getFirst();
        if (now.isBefore(sale.opensAt())) {
            throw notOpen(sale);
        }
        if (!settings.requireLine() || request.waits()) {
            return pnrs.book(request);
        }
        if (token == null || !line.startBooking(sale.id(), token)) {
            throw BookingException.conflict("LINE_REQUIRED", "특가는 대기열에서 차례가 된 뒤에 예약할 수 있습니다.");
        }
        boolean booked = false;
        try {
            Pnr pnr = pnrs.book(request);
            booked = true;
            return pnr;
        } finally {
            line.endBooking(sale.id(), token, booked);
        }
    }

    @Transactional
    public long create(String name, LocalDateTime opensAt, LocalDateTime closesAt, int admitLimit, String bookingClass, List<Long> flightIds) {
        NewId key = new NewId();
        sales.insert(key, name, opensAt, closesAt, admitLimit);
        flightIds.forEach(id -> sales.insertItem(key.getId(), id, bookingClass));
        return key.getId();
    }

    /** 새 특가를 만든 뒤 이 서버가 바로 알아차리게 한다. 다른 서버는 10초 안에 안다. */
    public void forgetSeats() {
        seatsOnSale = new Shared<>(Duration.ofSeconds(10), this::readSeats);
    }

    private SaleBoard open(long saleId) {
        SaleBoard board = board(saleId);
        LocalDateTime now = LocalDateTime.now(clock);
        if (now.isBefore(board.sale().opensAt())) {
            throw notOpen(board.sale());
        }
        if (!now.isBefore(board.sale().closesAt())) {
            throw BookingException.conflict("SALE_CLOSED", "이 특가는 끝났습니다.");
        }
        return board;
    }

    private static BookingException notOpen(Sale sale) {
        return BookingException.conflict("SALE_NOT_OPEN", "이 특가는 " + sale.opensAt().format(OPENS) + "에 열립니다.");
    }

    private SaleBoard read(long saleId) {
        Sale sale = sales.find(saleId);
        if (sale == null) {
            throw BookingException.notFound("SALE_NOT_FOUND", "특가를 찾을 수 없습니다.");
        }
        return new SaleBoard(sale, sales.items(saleId));
    }

    private Map<SeatClass, Sale> readSeats() {
        LocalDateTime now = LocalDateTime.now(clock);
        Map<Long, Sale> byId = new HashMap<>();
        sales.notClosed(now).forEach(s -> byId.put(s.id(), s));
        Map<SeatClass, Sale> seats = new HashMap<>();
        for (SaleMapper.SeatOnSale s : sales.seatsNotClosed(now)) {
            if (byId.containsKey(s.saleId())) {
                seats.put(new SeatClass(s.flightId(), s.bookingClass()), byId.get(s.saleId()));
            }
        }
        return seats;
    }
}

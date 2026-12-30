package study.air.sale;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import study.air.common.BookingException;
import study.air.common.FlightLine;
import study.air.common.NewId;
import study.air.common.Shared;
import study.air.flight.SeatClass;
import study.air.pnr.BookingRequest;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;

@Service
public class SaleService {
    /** 특가로 파는 등급. */
    public static final String SEAT_CLASS = "K";
    private static final DateTimeFormatter OPENS = DateTimeFormatter.ofPattern("M월 d일 HH:mm");

    private final SaleMapper sales;
    private final WaitingLine line;
    private final SaleProperties settings;
    private final PnrService pnrs;
    private final FlightLine flightLine;
    private final Clock clock;
    /** 몇 명이 몰려도 특가 하나의 남은 좌석은 서버마다 1초에 한 번쯤만 DB에서 읽는다. */
    private final Map<Long, Shared<SaleBoard>> boards = new ConcurrentHashMap<>();
    private volatile Shared<Map<SeatClass, Sale>> seatsOnSale;

    public SaleService(SaleMapper sales, WaitingLine line, SaleProperties settings, PnrService pnrs, FlightLine flightLine, Clock clock) {
        this.sales = sales;
        this.line = line;
        this.settings = settings;
        this.pnrs = pnrs;
        this.flightLine = flightLine;
        this.clock = clock;
        forgetSeats();
    }

    public List<Sale> notClosed() {
        return seatsOnSale.get().values().stream().distinct()
                .sorted(Comparator.comparing(Sale::opensAt).thenComparing(Sale::id)).toList();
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
        return board.soldOut() ? Place.of(null, Place.Status.SOLD_OUT) : line.enter(board.sale());
    }

    public Place look(long saleId, String token) {
        SaleBoard board = open(saleId);
        return board.soldOut() ? Place.of(token, Place.Status.SOLD_OUT) : line.look(board.sale(), token);
    }

    public Pnr book(BookingRequest request, String token) {
        return book(request, token, null);
    }

    /**
     * 특가 좌석은 입장한 사람만 예약한다. 다른 좌석과, 특가가 끝나고 남은 좌석은 줄 없이 예약한다.
     * key는 손님 화면이 만든 것으로, 답을 받지 못해 같은 키로 다시 부르면 처음 잡은 예약을 돌려준다.
     */
    public Pnr book(BookingRequest request, String token, String key) {
        return flightLine.through(request.segments().stream().map(BookingRequest.Segment::flightId).toList(), () -> bookInLine(request, token, key));
    }

    /** 데이터베이스는 여기서부터 쓴다. 줄 밖에서 한 번이라도 쓰면, 한 편에 몰린 손님이 다른 편 손님의 연결까지 차지한다. */
    private Pnr bookInLine(BookingRequest request, String token, String key) {
        // 좌석을 보기 전에 찾는다. 마지막 좌석을 잡고 답만 잃은 손님에게 매진이라고 하지 않기 위해서다.
        Pnr before = pnrs.booked(request, key);
        LocalDateTime now = LocalDateTime.now(clock);
        Map<SeatClass, Sale> onSale = onSale(request, now);
        List<Sale> wanted = request.segments().stream().map(s -> onSale.get(s.seat()))
                .filter(s -> s != null && now.isBefore(s.closesAt())).distinct().toList();
        if (before != null) {
            if (token != null) {
                wanted.forEach(s -> line.endBooking(s.id(), token, true));   // 처음 받은 서버가 꺼져 자리를 비우지 못했을 수 있다
            }
            return before;
        }
        if (wanted.isEmpty()) {
            return hold(request, key);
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
            return hold(request, key);
        }
        if (token == null || !line.startBooking(sale.id(), token, key)) {
            throw BookingException.conflict("LINE_REQUIRED", "특가는 대기열에서 차례가 된 뒤에 예약할 수 있습니다.");
        }
        boolean booked = false;
        try {
            Pnr pnr = hold(request, key);
            booked = true;
            return pnr;
        } finally {
            line.endBooking(sale.id(), token, booked);
        }
    }

    /**
     * 다른 서버에서 직원이 방금 연 특가는 이 서버가 10초까지 모른다. 그사이 줄을 서지 않고 특가 좌석을 사 가지 못하게,
     * 특가로 파는 등급인데 특가라고 알고 있지 않으면 데이터베이스에 한 번 더 물어본다.
     */
    private Map<SeatClass, Sale> onSale(BookingRequest request, LocalDateTime now) {
        Map<SeatClass, Sale> known = seatsOnSale.get();
        if (request.segments().stream().map(BookingRequest.Segment::seat)
                .anyMatch(seat -> seat.bookingClass().equals(SEAT_CLASS) && !known.containsKey(seat) && sales.seatNotClosed(seat, now))) {
            forgetSeats();
        }
        return seatsOnSale.get();
    }

    /** 같은 키가 두 서버에 동시에 왔으면, 늦은 쪽은 키가 겹쳤든 그사이 매진됐든 먼저 잡힌 예약을 돌려준다. */
    private Pnr hold(BookingRequest request, String key) {
        try {
            return pnrs.book(request, key);
        } catch (PnrService.AlreadyBooked | BookingException e) {
            Pnr first = pnrs.booked(request, key);
            if (first == null) {
                throw e;
            }
            return first;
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

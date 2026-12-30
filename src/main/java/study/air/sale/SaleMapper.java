package study.air.sale;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import study.air.common.NewId;
import study.air.flight.SeatClass;

@Mapper
public interface SaleMapper {
    record SeatOnSale(long saleId, long flightId, String bookingClass) {
    }

    Sale find(long id);

    List<Sale> notClosed(@Param("now") LocalDateTime now);

    List<SaleBoard.Item> items(long saleId);

    List<SeatOnSale> seatsNotClosed(@Param("now") LocalDateTime now);

    /** 끝나지 않은 특가에 걸린 좌석인지. */
    boolean seatNotClosed(@Param("seat") SeatClass seat, @Param("now") LocalDateTime now);

    void insert(@Param("key") NewId key, @Param("name") String name, @Param("opensAt") LocalDateTime opensAt, @Param("closesAt") LocalDateTime closesAt,
                @Param("admitLimit") int admitLimit);

    void insertItem(@Param("saleId") long saleId, @Param("flightId") long flightId, @Param("bookingClass") String bookingClass);
}

package study.air.fare;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import study.air.common.NewId;

@Mapper
public interface FareMapper {
    /** 편과 등급의 어른 운임과 그 등급의 이름표. */
    record ClassFare(long amount, String fareBasis, int childPercent, int ticketingMinutes) {
    }

    record Brand(String bookingClass, String fareBasis, String name, int childPercent, int ticketingMinutes, int bagKg) {
    }

    record Surcharge(String code, String name, FareItem.Kind kind, long adult, long child, long infant, boolean refundable) {
    }

    record Latest(long id, long total) {
    }

    ClassFare classFare(@Param("flightId") long flightId, @Param("bookingClass") String bookingClass);

    List<Brand> brands();

    List<Surcharge> surcharges();

    /** 남은 날에 맞는 줄 하나. */
    FareRule rule(@Param("fareBasis") String fareBasis, @Param("category") String category, @Param("days") long days);

    List<FareRule> rules();

    void store(@Param("key") NewId key, @Param("pnrId") long pnrId, @Param("total") long total, @Param("now") LocalDateTime now);

    void storeItems(@Param("id") long id, @Param("items") List<FareItem> items);

    Latest latest(long pnrId);

    List<FareItem> items(long storedFareId);
}

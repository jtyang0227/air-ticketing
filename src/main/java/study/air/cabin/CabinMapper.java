package study.air.cabin;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;

@Mapper
interface CabinMapper {
    record Head(String code, String aircraft, String front, String rear) {
    }

    List<Head> cabins();

    List<Cabin.Rows> rows(String cabin);
}

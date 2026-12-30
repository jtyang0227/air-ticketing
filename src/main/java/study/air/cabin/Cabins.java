package study.air.cabin;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

/** 비행기마다의 좌석 배치. 새 버전을 배포할 때만 달라지므로 한 번 읽어 서버가 들고 있는다. */
@Component
public class Cabins {
    private final CabinMapper mapper;
    private volatile Map<String, Cabin> known = Map.of();

    Cabins(CabinMapper mapper) {
        this.mapper = mapper;
    }

    /** 서버를 한 대씩 바꾸는 동안에는 새 서버가 넣은 비행기를 옛 서버가 만날 수 있다. 모르는 비행기면 다시 읽는다. */
    public Cabin of(String code) {
        if (!known.containsKey(code)) {
            known = mapper.cabins().stream().map(c -> new Cabin(c.code(), c.aircraft(), c.front(), c.rear(), mapper.rows(c.code())))
                    .collect(Collectors.toUnmodifiableMap(Cabin::code, Function.identity()));
        }
        return known.get(code);
    }
}

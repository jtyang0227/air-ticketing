package study.air.cabin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import study.air.AirTest;

/** 표에 적어 둔 좌석 배치가 docs/좌석표.md에 적은 실제 비행기와 같은지. */
class CabinTest extends AirTest {
    @Autowired Cabins cabins;

    @ParameterizedTest
    @ValueSource(strings = {"738-189", "738-174", "32Q-194", "AT7-70", "OLD-94"})
    void 좌석_수가_이름과_같고_앞에서부터_차례로_놓인다(String code) {
        List<Cabin.Seat> seats = cabins.of(code).seats();

        assertThat(code).endsWith("-" + seats.size());
        assertThat(cabins.of(code).capacity()).isEqualTo(seats.size());
        assertThat(seats).extracting(Cabin.Seat::no).doesNotHaveDuplicates();
        assertThat(seats).extracting(Cabin.Seat::place).isSorted().doesNotHaveDuplicates();
        assertThat(cabins.of(code).rows()).as("젖혀지지 않거나 창문이 없다고 적은 자리는 모두 있는 자리다")
                .allSatisfy(r -> assertThat((r.fixed() + r.noWindow()).chars()).allMatch(letter -> r.seats().indexOf(letter) >= 0));
    }

    @Test
    void 비행기마다_비상구_옆과_넓은_자리가_다르다() {
        assertThat(rows(s -> s.kind() == Cabin.Kind.EXIT)).isEqualTo(Map.of("738-189", List.of(15, 16), "738-174", List.of(15, 16),
                "32Q-194", List.of(11, 24), "AT7-70", List.of(1), "OLD-94", List.of(8)));
        assertThat(rows(s -> s.kind() == Cabin.Kind.WIDE)).isEqualTo(Map.of("738-189", List.of(), "738-174", List.of(1, 2, 3),
                "32Q-194", List.of(1, 2), "AT7-70", List.of(), "OLD-94", List.of()));
    }

    @Test
    void 실제_비행기에_없는_자리는_우리_비행기에도_없다() {
        assertThat(has("738-189", "1A", "1C", "2D", "32F")).containsOnly(true);
        assertThat(has("738-189", "1D", "1F", "33A")).containsOnly(false);
        assertThat(has("738-174", "3A", "3F", "6B", "32F")).containsOnly(true);
        assertThat(has("738-174", "1B", "3E", "4A", "5F")).containsOnly(false);
        assertThat(has("32Q-194", "2F", "5A", "10B", "10E", "11D", "23E", "24F", "37C")).containsOnly(true);
        assertThat(has("32Q-194", "1B", "3A", "4F", "10A", "10F", "11A", "23F", "24C", "37D")).containsOnly(false);
        assertThat(has("AT7-70", "1A", "17F", "18C")).containsOnly(true);
        assertThat(has("AT7-70", "2B", "9E", "18D", "19A")).containsOnly(false);
    }

    private Map<String, List<Integer>> rows(Predicate<Cabin.Seat> which) {
        return List.of("738-189", "738-174", "32Q-194", "AT7-70", "OLD-94").stream().collect(Collectors.toMap(code -> code,
                code -> cabins.of(code).seats().stream().filter(which).map(s -> Integer.valueOf(s.no().replaceAll("\\D", ""))).distinct().toList()));
    }

    private List<Boolean> has(String code, String... seats) {
        List<String> all = cabins.of(code).seats().stream().map(Cabin.Seat::no).toList();
        return List.of(seats).stream().map(all::contains).toList();
    }
}

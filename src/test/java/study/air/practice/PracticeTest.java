package study.air.practice;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import study.air.AirTest;
import study.air.sale.SaleBoard;

class PracticeTest extends AirTest {
    @Autowired PracticeController practice;

    /** 번호와 뜨는 날이 같으면 같은 편이다. 겹치면 직원이 결항시킬 편을 잘못 고른다. */
    @Test
    void 연습_특가를_여러_번_열어도_같은_날_같은_번호로_뜨는_편은_없다() {
        List<SaleBoard.Item> flights = Stream.generate(() -> practice.openSale(new PracticeController.NewSale(2, 1, 3600, 1, 1)).items())
                .limit(3).flatMap(List::stream).toList();

        assertThat(flights).hasSize(6).extracting(f -> f.flightNo() + " " + f.departureAt().toLocalDate()).doesNotHaveDuplicates();
    }
}

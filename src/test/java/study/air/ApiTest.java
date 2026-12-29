package study.air;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ApiTest {
    @Autowired MockMvc mvc;

    @Test
    void 형식이_틀린_요청은_400이다() throws Exception {
        for (String body : new String[] {
                "{}", "not json",
                "{\"segments\":[null],\"passengers\":[null],\"contactPhone\":\"010-0000-0000\"}",
                "{\"segments\":[{\"flightId\":1,\"bookingClass\":\"Y\"}],\"passengers\":[{\"type\":\"ADULT\",\"lastName\":\"홍\",\"firstName\":\"GILDONG\"}],\"contactPhone\":\"010-0000-0000\"}"}) {
            mvc.perform(post("/api/pnrs").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/flights?origin=GMP&destination=CJU&date=2027-13-01")).andExpect(status().isBadRequest());
        mvc.perform(checkIn("{\"passengerNo\":1,\"seatNo\":\"3G\"}")).andExpect(status().isBadRequest());
    }

    @Test
    void 없는_항공편과_없는_예약은_404와_이유를_준다() throws Exception {
        mvc.perform(post("/api/pnrs").contentType(MediaType.APPLICATION_JSON).content(
                "{\"segments\":[{\"flightId\":-1,\"bookingClass\":\"Y\"}],\"passengers\":[{\"type\":\"ADULT\",\"lastName\":\"HONG\",\"firstName\":\"GILDONG\"}],\"contactPhone\":\"010-0000-0000\"}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("FLIGHT_NOT_FOUND"));
        mvc.perform(get("/api/pnrs/ZZZZZZ?lastName=HONG")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PNR_NOT_FOUND"));
        mvc.perform(checkIn("{\"passengerNo\":1}")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PNR_NOT_FOUND"));
    }

    private static RequestBuilder checkIn(String seat) {
        return post("/api/pnrs/ZZZZZZ/segments/1/check-in").contentType(MediaType.APPLICATION_JSON).content("{\"lastName\":\"HONG\",\"seats\":[%s]}".formatted(seat));
    }
}

package study.air;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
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

    @Test
    void 이용_안내의_숫자는_코드가_쓰는_값이다() throws Exception {
        mvc.perform(get("/api/guide")).andExpect(status().isOk())
                .andExpect(jsonPath("$.maxSeats").value(9)).andExpect(jsonPath("$.groupFrom").value(7))
                .andExpect(jsonPath("$.salesCloseMinutes").value(60))
                .andExpect(jsonPath("$.checkInOpensMinutes").value(24 * 60)).andExpect(jsonPath("$.checkInClosesMinutes").value(30))
                .andExpect(jsonPath("$.exitRowAge").value(15)).andExpect(jsonPath("$.infantBelow").value(2)).andExpect(jsonPath("$.childBelow").value(12))
                .andExpect(jsonPath("$.waitlistPayMinutes").value(120)).andExpect(jsonPath("$.waitlistCloseMinutes").value(180))
                .andExpect(jsonPath("$.toldDelayMinutes").value(30)).andExpect(jsonPath("$.waivedDelayMinutes").value(60)).andExpect(jsonPath("$.waivedDays").value(7));
    }

    @Test
    @WithMockUser(authorities = {"SALES", "COUNSEL"})
    void 직원_화면이_보내는_요청도_형식을_확인한다() throws Exception {
        String sale = "{\"name\":\"%s\",\"opensAt\":\"2027-01-05T10:00\",\"closesAt\":\"2027-01-06T10:00\",\"admitLimit\":%s,\"seats\":%s,\"amount\":19900,\"flightIds\":[%s]}";
        for (String body : new String[] {"{}", sale.formatted(" ", 10, 5, "1"), sale.formatted("특가", 0, 5, "1"), sale.formatted("특가", 10, 0, "1"), sale.formatted("특가", 10, 5, ""), sale.formatted("특가", 10, 5, "null")}) {
            mvc.perform(post("/api/desk/sales").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        for (String body : new String[] {"{\"before\":[],\"after\":[]}", "{\"before\":[{\"bookingClass\":\"Y\",\"capacity\":-1,\"amount\":89000}],\"after\":[{\"bookingClass\":\"Y\",\"capacity\":1,\"amount\":89000}]}"}) {
            mvc.perform(post("/api/desk/flights/1/classes").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        String news = "{\"kind\":\"%s\",\"title\":\"%s\",\"body\":\"글\",\"startsAt\":%s,\"pinned\":%s}";
        for (String body : new String[] {"{}", news.formatted("NOTICE", "제목", "\"2027-01-05T10:00\"", false), news.formatted("GUIDE", " ", "\"2027-01-05T10:00\"", false), news.formatted("GUIDE", "가".repeat(61), "\"2027-01-05T10:00\"", false), news.formatted("GUIDE", "제목", null, false), news.formatted("GUIDE", "제목", "\"2027-01-05T10:00\"", null)}) {
            mvc.perform(post("/api/desk/news").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/desk/pnrs?q=&date=2027-01-05")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/desk/pnrs?q=kim")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/desk/flights/-1")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("FLIGHT_NOT_FOUND"));
        mvc.perform(post("/api/desk/sales/-1/close").with(csrf())).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SALE_NOT_FOUND"));
    }

    private static RequestBuilder checkIn(String seat) {
        return post("/api/pnrs/ZZZZZZ/segments/1/check-in").contentType(MediaType.APPLICATION_JSON).content("{\"lastName\":\"HONG\",\"seats\":[%s]}".formatted(seat));
    }
}

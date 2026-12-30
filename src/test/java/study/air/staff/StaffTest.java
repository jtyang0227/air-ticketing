package study.air.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static study.air.staff.Duty.COUNSEL;
import static study.air.staff.Duty.FLIGHT;
import static study.air.staff.Duty.MONEY;
import static study.air.staff.Duty.PRIVACY;
import static study.air.staff.Duty.SALES;
import static study.air.staff.Duty.SYSTEM;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import jakarta.servlet.http.Cookie;
import study.air.AirTest;
import study.air.boarding.CheckIn;
import study.air.disruption.Disruption.Reason;
import study.air.disruption.Disruptions;
import study.air.disruption.Rebooking;
import study.air.fare.PassengerType;
import study.air.pnr.BookingRequest;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;
import study.air.ticket.TicketService;

/** 직원의 로그인과 맡은 일, 접속기록. 화면이 하는 그대로 HTTP로 부른다. */
@AutoConfigureMockMvc
class StaffTest extends AirTest {
    private static final String PASSWORD = "right-one", IP = "10.0.0.7";
    /** 맡은 일마다 열리는 읽기 주소. 여기 없는 일은 403을 받아야 한다. */
    private static final Map<String, Set<Duty>> OPEN = Map.of(
            "/api/desk/pnrs?q=kim&date=2027-01-05", Set.of(COUNSEL), "/api/work", Set.of(COUNSEL),
            "/api/operations/2027-01-05", Set.of(FLIGHT, SALES), "/api/desk/flights/{flight}", Set.of(FLIGHT, SALES),
            "/api/desk/flights/{flight}/passengers", Set.of(FLIGHT), "/api/gates/{flight}", Set.of(FLIGHT),
            "/api/desk/sales", Set.of(SALES), "/api/settlements/2027-01-05", Set.of(MONEY),
            "/api/desk/watch", Set.of(SYSTEM), "/api/staff/privacy?date=2027-01-05", Set.of(PRIVACY));

    @Autowired MockMvc mvc;
    @Autowired StaffMapper staff;
    @Autowired PasswordEncoder passwords;
    @Autowired PnrService pnrs;
    @Autowired TicketService tickets;
    @Autowired CheckIn checkIn;
    @Autowired Disruptions disruptions;
    @Autowired Rebooking rebooking;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping addresses;
    private long flight;
    private int keys;

    @BeforeEach
    void hire() {
        List.of("staff_session", "staff_duty", "staff").forEach(table -> jdbc.update("DELETE FROM " + table));
        String kept = passwords.encode(PASSWORD);
        for (Duty duty : Duty.values()) {
            String loginId = duty.name().toLowerCase();
            staff.add(loginId, duty.name(), kept);
            staff.give(loginId, duty);
        }
        flight = flight("ZX101", day.atTime(9, 0), "Y", 94);
    }

    // ---------- 로그인과 맡은 일 ----------

    @Test
    void 들어오지_않으면_직원_주소는_모두_닫혀_있고_손님_주소는_그대로_열려_있다() throws Exception {
        for (String path : OPEN.keySet()) {
            mvc.perform(get(path, flight)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("LOGIN"));
        }
        for (String path : List.of("/api/sales", "/api/news", "/api/guide", "/api/flights/status?date=2027-01-05")) {
            mvc.perform(get(path)).andExpect(status().isOk());
        }
    }

    @Test
    void 맡은_일의_주소만_열린다() throws Exception {
        for (Duty duty : Duty.values()) {
            StaffBrowser browser = enter(duty);
            browser.send(get("/api/staff/me")).andExpect(jsonPath("$.name").value(duty.name())).andExpect(jsonPath("$.duties[0]").value(duty.name()));
            for (var address : OPEN.entrySet()) {
                int answer = browser.send(get(address.getKey(), flight)).andReturn().getResponse().getStatus();
                assertThat(answer).as(duty + " " + address.getKey()).isEqualTo(address.getValue().contains(duty) ? 200 : 403);
            }
        }
        // 볼 수 있어도 고치지는 못하는 것
        enter(SALES).send(post("/api/operations/flights/{id}/cancel", flight)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_MY_DUTY"));
        enter(FLIGHT).send(post("/api/desk/flights/{id}/classes", flight)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_MY_DUTY"));
    }

    /** 새 주소를 만들면 손님 것이라고 여기에 적거나, StaffSecurity에서 맡을 일을 정해야 한다. 잊으면 이 시험이 알려 준다. */
    @Test
    void 손님_것이_아닌_주소에는_모두_맡을_직원이_있다() throws Exception {
        List<String> guest = List.of("/api/pnrs", "/api/quotes", "/api/flights", "/api/planes", "/api/fares", "/api/fare-rules", "/api/news", "/api/guide", "/api/sales", "/api/agent/conversations", "/api/practice", "/error");
        Set<String> rest = new TreeSet<>();
        addresses.getHandlerMethods().keySet().forEach(info -> rest.addAll(info.getPatternValues()));
        rest.removeIf(path -> guest.stream().anyMatch(open -> path.equals(open) || path.startsWith(open + "/")));
        assertThat(rest).contains("/api/desk/pnrs", "/api/gates/{flightId}", "/api/agent/memory");

        List<StaffBrowser> all = new ArrayList<>();
        for (Duty duty : Duty.values()) {
            all.add(enter(duty));
        }
        for (String path : rest) {
            String url = path.replaceAll("\\{date}", "2027-01-05").replaceAll("\\{\\w+}", "0");
            mvc.perform(get(url)).andExpect(status().isUnauthorized());
            int open = 0;
            for (StaffBrowser browser : all) {
                open += browser.send(get(url)).andReturn().getResponse().getStatus() == 403 ? 0 : 1;
            }
            assertThat(open).as(path + "를 열 수 있는 일").isPositive();
        }
    }

    @Test
    void 다섯_번_틀린_아이디는_10분_동안_맞는_비밀번호로도_들어오지_못한다() throws Exception {
        StaffBrowser browser = new StaffBrowser(mvc, IP);
        for (int i = 0; i < 4; i++) {
            browser.enter("money", "wrong").andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("LOGIN_FAILED"));
        }
        browser.enter("money", PASSWORD).andExpect(status().isNoContent());   // 들어오면 세던 수도 처음으로 돌아간다
        for (int i = 0; i < 5; i++) {
            browser.enter("money", "wrong").andExpect(status().isUnauthorized());
        }
        String locked = browser.enter("money", PASSWORD).andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        assertThat(locked).as("막혔는지, 없는 아이디인지 가려 말하지 않는다")
                .isEqualTo(browser.enter("nobody", PASSWORD).andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString());
        browser.enter("sales", PASSWORD).andExpect(status().isNoContent());

        clock.forward(Duration.ofMinutes(10).plusSeconds(1));
        browser.enter("money", PASSWORD).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT password FROM staff WHERE login_id = 'money'", String.class)).startsWith("$2").doesNotContain(PASSWORD);
    }

    @Test
    void 한꺼번에_찍어도_비밀번호를_다섯_번만_견준다() throws Exception {
        long id = staff.find("money").id();
        LocalDateTime now = LocalDateTime.now(clock);
        List<Integer> tries = new java.util.concurrent.CopyOnWriteArrayList<>();
        together(30, no -> tries.add(staff.tried(id, StaffLogin.MOST, now, now.plus(StaffLogin.LOCK))));
        assertThat(tries).hasSize(30).filteredOn(allowed -> allowed == 1).hasSize(5);
    }

    @Test
    void 다른_사이트가_시킨_요청은_막고_나가거나_오래_쓰지_않으면_다시_들어와야_한다() throws Exception {
        StaffBrowser browser = enter(MONEY);
        Cookie session = browser.cookies.get("ZXSTAFF");
        assertThat(session.isHttpOnly()).as("화면의 스크립트가 읽지 못한다").isTrue();
        assertThat(session.getAttribute("SameSite")).isEqualTo("Strict");

        LocalDate yesterday = LocalDate.now(clock).minusDays(1);
        browser.sendAs(post("/api/settlements/{date}/close", yesterday)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("OLD_PAGE"));
        browser.send(post("/api/settlements/{date}/close", yesterday)).andExpect(status().isOk());

        jdbc.update("UPDATE staff_session SET last_access_time = last_access_time - 1801000, expiry_time = expiry_time - 1801000");
        browser.send(get("/api/staff/me")).andExpect(status().isUnauthorized());

        browser.enter("money", PASSWORD);
        browser.send(post("/api/staff/logout")).andExpect(status().isNoContent());
        browser.send(get("/api/staff/me")).andExpect(status().isUnauthorized());
        assertThat(count("staff_session")).isZero();
    }

    // ---------- 가리기와 접속기록 ----------

    @Test
    void 목록에서는_이름과_연락처를_가리고_예약_하나를_열_때만_다_보여_준다() throws Exception {
        Pnr kim = book("Kim", "Yuna");
        StaffBrowser counsel = enter(COUNSEL);
        counsel.send(get("/api/desk/pnrs?q=kim&date=" + day)).andExpect(jsonPath("$.found[0].name").value("KIM Y***")).andExpect(jsonPath("$.found[0].phone").value("010-****-5678"));
        counsel.send(get("/api/desk/pnrs/" + kim.locator())).andExpect(jsonPath("$.pnr.passengers[0].firstName").value("YUNA")).andExpect(jsonPath("$.pnr.contactPhone").value("010-1234-5678"));
        enter(FLIGHT).send(get("/api/desk/flights/{id}/passengers", flight)).andExpect(jsonPath("$[0].name").value("KIM Y***")).andExpect(jsonPath("$[0].phone").value("010-****-5678"));

        assertThat(List.of(Mask.phone("01012345678"), Mask.phone("+82-10-1234-5678"), Mask.phone("02-123-4567"))).containsExactly("010****5678", "+82-1*-****-5678", "02-1**-4567");
        assertThat(List.of(Mask.name("LEE A"), Mask.name("KIM MIN JI"))).containsExactly("LEE *", "KIM M** **");
    }

    @Test
    void 결항해_고르고_있는_손님은_운항_직원만_본다() throws Exception {
        Pnr kim = book("Kim", "Yuna");
        tickets.pay(kim.locator(), "KIM", kim.total(), new TicketService.Card("test-0001", "key-1000000" + ++keys));
        disruptions.cancel(flight, Reason.WEATHER);
        rebooking.run();
        enter(FLIGHT).send(get("/api/operations/" + day)).andExpect(jsonPath("$.choosing[0].contactPhone").value("010-****-5678"));
        enter(SALES).send(get("/api/operations/" + day)).andExpect(jsonPath("$.flights.length()").value(1)).andExpect(jsonPath("$.choosing").isEmpty());
    }

    @Test
    void 손님의_정보를_볼_때마다_누가_어디서_누구를_보았는지_남는다() throws Exception {
        LocalDateTime departure = LocalDateTime.now(clock).withNano(0).plusHours(20);
        flight = flight("ZX103", departure, "Y", 94);
        Pnr kim = book("Kim", "Yuna"), lee = book("Lee", "Jiho");
        tickets.pay(kim.locator(), "KIM", kim.total(), new TicketService.Card("test-0001", "key-1000000" + ++keys));
        checkIn.checkIn(kim.locator(), "KIM", 1, List.of(new CheckIn.Wish(1, "1A")), false);

        StaffBrowser counsel = enter(COUNSEL), gate = enter(FLIGHT);
        counsel.send(get("/api/desk/pnrs?q=5678&date=" + departure.toLocalDate()));
        counsel.send(get("/api/desk/pnrs?q=park&date=" + departure.toLocalDate()));   // 아무도 찾지 못했다
        counsel.send(get("/api/desk/pnrs/" + kim.locator().toLowerCase()));
        gate.send(get("/api/desk/flights/{id}/passengers", flight));
        for (int i = 0; i < 3; i++) {
            gate.send(get("/api/gates/{id}", flight));   // 1초마다 다시 읽는다
        }
        clock.forward(Duration.ofMinutes(10));
        gate.send(get("/api/gates/{id}", flight));

        String label = "ZX103 " + departure.toLocalDate();
        assertThat(seen()).containsExactlyInAnyOrder(
                "COUNSEL FIND " + lee.locator() + " " + kim.locator() + " 2", "COUNSEL OPEN " + kim.locator() + " 1",
                "FLIGHT PASSENGERS " + label + " 2", "FLIGHT GATE " + label + " 1", "FLIGHT GATE " + label + " 1");
        assertThat(jdbc.queryForList("SELECT DISTINCT ip FROM privacy_log l JOIN staff s ON s.id = l.staff_id", String.class)).containsExactly(IP);
    }

    @Test
    void 기록을_남기지_못하면_손님의_정보도_주지_않고_남긴_기록은_고치거나_지울_수_없다() throws Exception {
        Pnr kim = book("Kim", "Yuna");
        StaffBrowser strange = new StaffBrowser(mvc, "x".repeat(46));   // 적을 칸보다 길어 기록이 실패한다
        strange.enter("counsel", PASSWORD);
        assertThatThrownBy(() -> strange.send(get("/api/desk/pnrs/" + kim.locator()))).hasMessageContaining("ORA-12899");

        enter(COUNSEL).send(get("/api/desk/pnrs/" + kim.locator())).andExpect(status().isOk());
        for (String sql : List.of("UPDATE privacy_log SET people = 0", "DELETE FROM privacy_log", "TRUNCATE TABLE privacy_log")) {
            assertThatThrownBy(() -> jdbc.execute(sql)).as(sql).hasMessageContaining("ORA-05715");
        }
        assertThat(seen()).hasSize(1);
    }

    @Test
    void 책임자는_직원마다_한_시간에_예약을_가장_많이_연_수를_본다() throws Exception {
        Pnr kim = book("Kim", "Yuna");
        StaffBrowser counsel = enter(COUNSEL);
        LocalDate date = LocalDate.now(clock).plusDays(3);
        forwardTo(date.minusDays(1).atTime(23, 30));
        look(counsel, kim, 2);
        forwardTo(date.atTime(0, 20));   // 자정을 넘긴 한 시간에 모두 다섯 번
        look(counsel, kim, 3);
        forwardTo(date.atTime(10, 0));
        look(counsel, kim, 4);
        enter(FLIGHT).send(get("/api/desk/flights/{id}/passengers", flight));

        enter(PRIVACY).send(get("/api/staff/privacy?date=" + date)).andExpect(status().isOk())
                .andExpect(jsonPath("$.viewers.length()").value(2)).andExpect(jsonPath("$.viewers[0].staff").value("COUNSEL"))
                .andExpect(jsonPath("$.viewers[0].views").value(7)).andExpect(jsonPath("$.viewers[0].people").value(7)).andExpect(jsonPath("$.viewers[0].busiest").value(5))
                .andExpect(jsonPath("$.viewers[1].busiest").value(0))
                .andExpect(jsonPath("$.rows.length()").value(8)).andExpect(jsonPath("$.rows[0].at").value(date + "T10:00:00")).andExpect(jsonPath("$.more").value(false));
    }

    // ---------- 도구 ----------

    private StaffBrowser enter(Duty duty) throws Exception {
        StaffBrowser browser = new StaffBrowser(mvc, IP);
        browser.enter(duty.name().toLowerCase(), PASSWORD).andExpect(status().isNoContent());
        return browser;
    }

    private Pnr book(String lastName, String firstName) {
        return pnrs.book(new BookingRequest(List.of(seg(flight, "Y")), List.of(new BookingRequest.Passenger(PassengerType.ADULT, lastName, firstName, null, null)), "010-1234-5678", null, null));
    }

    private void forwardTo(LocalDateTime time) {
        clock.forward(Duration.between(LocalDateTime.now(clock), time));
    }

    private static void look(StaffBrowser browser, Pnr pnr, int times) throws Exception {
        for (int i = 0; i < times; i++) {
            browser.send(get("/api/desk/pnrs/" + pnr.locator())).andExpect(status().isOk());
        }
    }

    /** 이 시험의 직원이 남긴 기록. 표를 비울 수 없으므로 직원을 새로 만들어 앞의 시험과 가린다. */
    private List<String> seen() {
        return jdbc.queryForList("SELECT s.login_id, l.work, l.target, l.people FROM privacy_log l JOIN staff s ON s.id = l.staff_id").stream()
                .map(row -> ("" + row.get("LOGIN_ID")).toUpperCase() + " " + row.get("WORK") + " " + row.get("TARGET") + " " + row.get("PEOPLE")).toList();
    }
}

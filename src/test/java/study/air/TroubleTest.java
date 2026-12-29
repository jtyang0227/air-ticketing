package study.air;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.payment.PaymentCompany;
import study.air.pnr.Pnr;
import study.air.pnr.PnrMapper;
import study.air.sale.SaleService;
import study.air.ticket.PaymentRecovery;
import study.air.ticket.TicketService;

/** 한 곳이 고장 나도 나머지는 계속 팔리는지 본다. 보통 스레드를 다섯 개만 둔 진짜 서버도 함께 켠다. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "server.tomcat.threads.max=5")
@AutoConfigureMockMvc
class TroubleTest extends AirTest {
    @Autowired SaleService sales;
    @Autowired TicketService tickets;
    @Autowired PaymentRecovery recovery;
    @Autowired TransactionTemplate tx;
    @Autowired PnrMapper pnrRows;
    @Autowired MockMvc mvc;
    @MockitoSpyBean PaymentCompany company;
    @Value("${air.pay.at-once}") int atOnce;
    @LocalServerPort int port;

    @Test
    void 누가_한_편을_잠근_채_두어도_다른_편을_사는_손님은_기다리지_않는다() throws Exception {
        long stuck = flight("ZX101", day.atTime(9, 0), "Y", 60);
        long other = flight("ZX105", day.atTime(15, 0), "Y", 5);
        List<Future<Pnr>> waiting = new ArrayList<>();
        try (ExecutorService guests = Executors.newVirtualThreadPerTaskExecutor()) {
            tx.executeWithoutResult(s -> {
                flights.takeSeats(stuck, "Y", 1);
                for (int i = 0; i < 40; i++) {
                    waiting.add(guests.submit(() -> book(stuck)));
                }
                pause(500);   // 40명이 모두 그 편 앞에 설 때까지
                assertThat(CompletableFuture.supplyAsync(() -> book(other), guests).orTimeout(3, SECONDS).join().status()).isEqualTo(Pnr.Status.HELD);
                s.setRollbackOnly();
            });
            for (Future<Pnr> guest : waiting) {
                assertThat(guest.get(10, SECONDS).status()).isEqualTo(Pnr.Status.HELD);
            }
        }
        assertThat(available(stuck, "Y")).isEqualTo(20);
    }

    @Test
    void 누가_잠근_줄은_5초만_기다리고_물러나_다시_눌러_보라고_알린다() {
        long stuck = flight("ZX101", day.atTime(9, 0), "Y", 60);
        Pnr mine = book(flight("ZX105", day.atTime(15, 0), "Y", 5));

        tx.executeWithoutResult(s -> {
            flights.takeSeats(stuck, "Y", 1);
            pnrRows.findForUpdate(mine.locator());
            // 좌석이 잠긴 편을 예약하는 손님과, 자기 예약이 잠긴 손님
            var booking = CompletableFuture.runAsync(() -> assertBusy("/api/pnrs", """
                    {"segments":[{"flightId":%d,"bookingClass":"Y"}],"contactPhone":"010-0000-0000",
                     "passengers":[{"type":"ADULT","lastName":"HONG","firstName":"GILDONG"}]}""".formatted(stuck)));
            var paying = CompletableFuture.runAsync(() -> assertBusy("/api/pnrs/" + mine.locator() + "/payment", """
                    {"lastName":"HONG","total":%d,"cardToken":"test-1111"}""".formatted(mine.total())));
            CompletableFuture.allOf(booking, paying).orTimeout(8, SECONDS).join();
            s.setRollbackOnly();
        });
        assertThat(count("pnr")).as("물러난 손님은 아무것도 남기지 않는다").isEqualTo(1);
        assertThat(available(stuck, "Y")).isEqualTo(60);
        assertThat(pay(mine).status()).as("풀린 뒤에 다시 누르면 된다").isEqualTo(Pnr.Status.TICKETED);
    }

    private void assertBusy(String path, String body) {
        try {
            mvc.perform(post(path).header("Idempotency-Key", "key-of-busy-guest").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("BUSY"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void 결제_회사의_답을_기다리는_손님이_보통_스레드보다_많아도_다른_손님은_바로_답을_받는다() throws Exception {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 60);
        List<Pnr> held = IntStream.range(0, 20).mapToObj(i -> book(flight)).toList();
        CountDownLatch asked = new CountDownLatch(20);
        CountDownLatch answers = new CountDownLatch(1);
        holdAnswers(asked, answers);
        HttpClient guest = HttpClient.newHttpClient();
        try {
            var paying = held.stream().map(pnr -> guest.sendAsync(HttpRequest.newBuilder(url("/api/pnrs/" + pnr.locator() + "/payment"))
                    .header("Content-Type", "application/json").header("Idempotency-Key", "key-" + pnr.locator())
                    .POST(BodyPublishers.ofString("""
                            {"lastName":"HONG","total":%d,"cardToken":"test-1111"}""".formatted(pnr.total()))).build(), BodyHandlers.ofString())).toList();
            assertThat(asked.await(5, SECONDS)).as("스무 명이 모두 결제 회사까지 갔다").isTrue();

            var looking = guest.sendAsync(HttpRequest.newBuilder(url("/api/flights?origin=GMP&destination=CJU&seats=1&date=" + day)).build(), BodyHandlers.ofString());
            assertThat(looking.get(3, SECONDS).body()).contains("ZX101");
            answers.countDown();
            for (var answer : paying) {
                assertThat(answer.get(10, SECONDS).body()).contains("TICKETED");
            }
        } finally {
            answers.countDown();
        }
    }

    private URI url(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    /** 결제 회사가 물음을 받고도 answers가 열릴 때까지 답하지 않게 한다. */
    private void holdAnswers(CountDownLatch asked, CountDownLatch answers) throws Exception {
        doAnswer(call -> {
            asked.countDown();
            answers.await();
            return call.callRealMethod();
        }).when(company).approve(anyLong(), anyLong(), anyString());
    }

    @Test
    void 결제_회사가_멈춰도_정한_수만큼만_기다리고_나머지는_바로_안다() throws Exception {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 60);
        List<Pnr> held = IntStream.range(0, atOnce + 1).mapToObj(i -> book(flight)).toList();
        CountDownLatch asked = new CountDownLatch(atOnce);
        CountDownLatch answers = new CountDownLatch(1);
        holdAnswers(asked, answers);

        List<Future<Pnr>> paying = new ArrayList<>();
        try (ExecutorService guests = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                held.subList(0, atOnce).forEach(pnr -> paying.add(guests.submit(() -> pay(pnr))));
                assertThat(asked.await(10, SECONDS)).isTrue();
                Future<?> oneMore = guests.submit(() -> assertCode("PAYMENT_BUSY", () -> pay(held.getLast())));
                oneMore.get(3, SECONDS);
            } finally {
                answers.countDown();
            }
            for (Future<Pnr> guest : paying) {
                assertThat(guest.get(10, SECONDS).status()).isEqualTo(Pnr.Status.TICKETED);
            }
        }
        assertThat(pay(held.getLast()).status()).as("보내지 않은 결제라 다시 누르면 된다").isEqualTo(Pnr.Status.TICKETED);
    }

    @Test
    void 승인된_뒤에_데이터베이스가_잠깐_막히면_결제를_취소하지_않고_이어서_발권한다() throws Exception {
        Pnr mine = book(flight("ZX101", day.atTime(9, 0), "Y", 5));
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch free = new CountDownLatch(1);
        try (ExecutorService staff = Executors.newVirtualThreadPerTaskExecutor()) {
            doAnswer(call -> {
                Object approved = call.callRealMethod();
                staff.submit(() -> tx.executeWithoutResult(s -> {
                    pnrRows.findForUpdate(mine.locator());
                    locked.countDown();
                    await(free, 8);   // 발권은 5초를 기다리고 물러난다. 그때 취소하려 들면 취소가 기다리는 사이에 풀려서 정말로 취소된다
                }));
                locked.await();
                return approved;
            }).when(company).approve(anyLong(), anyLong(), anyString());

            assertThat(pay(mine).status()).as("손님에게는 확인하는 중으로 보인다").isEqualTo(Pnr.Status.TICKETING);
            free.countDown();
        } finally {
            free.countDown();
        }
        assertThat(pay(mine).status()).as("다시 눌러도 결제를 새로 시작하지 않는다").isEqualTo(Pnr.Status.TICKETING);

        recovery.finishBefore(LocalDateTime.now(clock).plusSeconds(1));

        assertThat(pay(mine).status()).isEqualTo(Pnr.Status.TICKETED);
        assertThat(jdbc.queryForList("SELECT type || ' ' || status FROM payment", String.class)).containsExactly("APPROVE DONE");
    }

    private static void await(CountDownLatch latch, int seconds) {
        try {
            latch.await(seconds, SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Pnr book(long flight) {
        return sales.book(request(List.of(seg(flight, "Y")), adult()), null);
    }

    private Pnr pay(Pnr pnr) {
        return tickets.pay(pnr.locator(), "HONG", pnr.total(), new TicketService.Card("test-1111", "key-" + pnr.locator()));
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

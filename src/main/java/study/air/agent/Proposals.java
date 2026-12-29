package study.air.agent;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.UUID;

import org.springframework.stereotype.Component;

import study.air.agent.Conversations.Conversation;
import study.air.common.BookingException;
import study.air.flight.SeatClass;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;
import study.air.ticket.TicketService;

/**
 * 에이전트는 돈이 움직이는 일을 제안만 하고, 실행은 손님이 화면에서 확인 표를 쓸 때 한다.
 * 확인 표는 화면에만 주므로 모델이 스스로 확인할 방법이 없다.
 */
@Component
class Proposals {
    enum Action {
        ISSUE, CANCEL, VOID, REFUND, REISSUE
    }

    /** amount는 ISSUE와 REISSUE에서는 낼 돈(REISSUE는 0보다 작으면 돌려받을 돈), 나머지에서는 돌려받을 돈이다. */
    record Proposal(String token, Action action, String locator, long amount, LocalDateTime expiresAt) {
    }

    private static final Duration LIFE = Duration.ofMinutes(5);

    private final AgentMapper rows;
    private final TicketService tickets;
    private final PnrService pnrs;
    private final Clock clock;

    Proposals(AgentMapper rows, TicketService tickets, PnrService pnrs, Clock clock) {
        this.rows = rows;
        this.tickets = tickets;
        this.pnrs = pnrs;
        this.clock = clock;
    }

    /** 금액은 모델이 말한 값을 받지 않고 여기서 다시 계산한다. 할 수 없는 일이면 그 까닭으로 멈춘다. */
    Proposal propose(Conversation talk, Action action, String locator, Integer segmentNo, SeatClass to) {
        String lastName = talk.lastName(locator);
        Pnr pnr = pnrs.retrieve(locator, lastName);
        long amount = switch (action) {
            case ISSUE -> {
                PnrService.requireHeld(pnr.status());
                yield pnr.total();
            }
            case CANCEL -> {
                if (pnr.status() != Pnr.Status.WAITLISTED) {
                    PnrService.requireHeld(pnr.status());
                }
                yield 0;
            }
            case VOID -> tickets.voidQuote(locator, lastName);
            case REFUND -> {
                long back = tickets.refundQuote(locator, lastName).total();
                refuseIfVoidIsBetter(locator, lastName, back);
                yield back;
            }
            case REISSUE -> tickets.reissueQuote(locator, lastName, segmentNo, to).charge();
        };
        String token = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now(clock);
        rows.propose(talk.id(), action, pnr.locator(), segmentNo, to == null ? null : to.flightId(), to == null ? null : to.bookingClass(), amount,
                hash(token), now, now.plus(LIFE));
        return new Proposal(token, action, pnr.locator(), amount, now.plus(LIFE));
    }

    /** 손님이 화면에서 확인 단추를 눌렀을 때만 부른다. 그사이 금액이 달라졌으면 실행하지 않고 멈춘다. */
    Pnr confirm(Conversation talk, String token, String cardToken) {
        AgentMapper.ProposalRow p = rows.find(talk.id(), hash(token));
        if (p != null && p.charges() && cardToken == null) {
            throw BookingException.invalid("CARD_REQUIRED", "결제할 카드가 필요합니다.");
        }
        if (p == null || rows.use(p.id(), LocalDateTime.now(clock)) == 0) {
            throw BookingException.conflict("PROPOSAL_GONE", "확인할 수 있는 5분이 지났거나 이미 쓴 제안입니다. 다시 말씀해 주세요.");
        }
        String lastName = talk.lastName(p.locator());
        TicketService.Card card = p.charges() ? new TicketService.Card(cardToken, "proposal-" + p.id()) : null;
        return switch (p.action()) {
            case ISSUE -> tickets.pay(p.locator(), lastName, p.amount(), card);
            case CANCEL -> pnrs.cancel(p.locator(), lastName);
            case VOID -> tickets.voidTickets(p.locator(), lastName);
            case REFUND -> tickets.refund(p.locator(), lastName, p.amount());
            case REISSUE -> tickets.reissue(p.locator(), lastName, p.segmentNo(), p.to(), p.amount(), card);
        };
    }

    /** 무효로 하면 더 많이 돌려받는데 환불을 제안하면 손님이 손해를 본다. */
    private void refuseIfVoidIsBetter(String locator, String lastName, long refund) {
        long all;
        try {
            all = tickets.voidQuote(locator, lastName);
        } catch (BookingException e) {
            return;
        }
        if (all > refund) {
            throw BookingException.conflict("VOID_IS_BETTER", "오늘 발권한 항공권이라 무효로 하면 %,d원을 돌려받는다. 환불(%,d원) 대신 VOID로 제안해야 한다.".formatted(all, refund));
        }
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

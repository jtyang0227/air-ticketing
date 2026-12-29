package study.air.practice;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import study.air.notice.MessageCompany;

/** 문자 회사 흉내. 실제 문자는 나가지 않고, 받은 글을 sms_message 표에 적기만 한다. */
@Component
class PracticeMessageCompany implements MessageCompany {
    @Mapper
    interface Received {
        @Insert("INSERT INTO sms_message (notice_id, phone, body, received_at) VALUES (#{m.id}, #{m.phone}, #{m.body}, #{now})")
        void add(@Param("m") Message message, @Param("now") LocalDateTime now);
    }

    private final Received received;
    private final Clock clock;

    PracticeMessageCompany(Received received, Clock clock) {
        this.received = received;
        this.clock = clock;
    }

    @Override
    public void send(List<Message> messages) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("DB 트랜잭션을 열어 둔 채로 문자 회사를 부르면 안 됩니다.");
        }
        for (Message message : messages) {
            try {
                received.add(message, LocalDateTime.now(clock));
            } catch (DuplicateKeyException e) {
                // 같은 번호가 다시 왔다. 이미 보낸 문자다.
            }
        }
    }
}

package study.air.notice;

import java.util.List;

import study.air.common.Outside;

/** 문자 회사. 같은 번호의 문자를 두 번 부탁해도 한 번만 보낸다. 받지 못했으면 예외를 낸다. */
@Outside("문자 회사")
public interface MessageCompany {
    record Message(long id, String phone, String body) {
    }

    void send(List<Message> messages);
}

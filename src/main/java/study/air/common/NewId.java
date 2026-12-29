package study.air.common;

/** 데이터베이스가 만들어 준 번호를 받아 오는 상자(MyBatis keyProperty). */
public class NewId {
    private long id;

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }
}

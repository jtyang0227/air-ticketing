package study.air.staff;

/** 직원이 맡는 일. 맡은 일마다 열리는 주소가 다르다(StaffSecurity). */
public enum Duty {
    /** 예약 상담 */
    COUNSEL,
    /** 운항과 탑승구 */
    FLIGHT,
    /** 좌석과 운임, 특가, 공지 */
    SALES,
    /** 정산 */
    MONEY,
    /** 성능 화면, AIR의 메모리 */
    SYSTEM,
    /** 직원들의 접속기록 점검. 손님의 정보는 보지 못한다 */
    PRIVACY
}

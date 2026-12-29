package study.air.agent;

import java.util.List;

/**
 * 규칙 노트 하나. knowledge 폴더의 "## 번호 제목" 한 덩어리와 같다.
 *
 * @param quotes  원문에서 그대로 옮긴 문장
 * @param source  원문 파일(명세 이름 또는 안내서 이름)
 * @param where   그 파일 안의 위치(항목 이름이나 제목)
 * @param meaning 무슨 뜻인지
 * @param ours    이 가상 항공사가 어떻게 따르는지
 */
public record Note(String id, String title, List<String> quotes, String source, String where, String meaning, String ours) {
}

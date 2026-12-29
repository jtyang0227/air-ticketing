package study.air.agent;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.common.BookingException;

/**
 * 에이전트의 기억. 아마데우스 명세에서 뽑은 규칙 노트로 시작하고, 쓰면서 모르는 질문이 나오면 적어 두었다가
 * 사람이 승인한 답만 새 기억으로 더한다.
 */
@Component
public class Memory implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(Memory.class);

    /** closeness는 질문과 뜻이 가까운 정도(1이 가장 가까움). 낱말로만 찾았으면 비어 있다. */
    public record Found(String id, String title, String body, String source, Double closeness) {
    }

    private final MemoryMapper notes;
    private final Gemini gemini;
    private final TransactionTemplate tx;
    private final Clock clock;

    Memory(MemoryMapper notes, Gemini gemini, TransactionTemplate tx, Clock clock) {
        this.notes = notes;
        this.gemini = gemini;
        this.tx = tx;
        this.clock = clock;
    }

    /** 앱이 뜨는 것을 막지 않도록 뒤에서 한다. */
    @Override
    public void run(ApplicationArguments args) {
        Thread.startVirtualThread(this::prepare);
    }

    /** knowledge 폴더와 표를 맞추고, 새로 생기거나 바뀐 노트의 뜻을 숫자로 바꾼다. */
    void prepare() {
        LocalDateTime now = LocalDateTime.now(clock);
        List<Note> files = KnowledgeNotes.load();
        files.forEach(n -> notes.save(n.id(), "SPEC", n.title(), n.meaning() + " 우리 항공사: " + n.ours(), n.source() + " " + n.where(), now));
        notes.removeOldSpecs(files.stream().map(Note::id).toList());
        embedNew();
    }

    private void embedNew() {
        try {
            for (List<MemoryMapper.Row> batch = notes.withoutEmbedding(); !batch.isEmpty(); batch = notes.withoutEmbedding()) {
                List<String> vectors = gemini.embed(batch.stream().map(n -> n.title() + "\n" + n.body()).toList(), false);
                for (int i = 0; i < batch.size(); i++) {
                    notes.setEmbedding(batch.get(i).id(), vectors.get(i));
                }
            }
        } catch (BookingException e) {
            log.warn("기억을 숫자로 바꾸지 못했습니다. 낱말로만 찾습니다.");
        }
    }

    /** 뜻이 가까운 순서와 낱말이 겹치는 순서를 합쳐서 고른다. 제미나이를 쓸 수 없으면 낱말로만 찾는다. */
    public List<Found> find(String question, int count) {
        Map<String, Double> closeness = byMeaning(question);
        List<MemoryMapper.Row> all = notes.all();
        Map<String, Double> score = new HashMap<>();
        addRanks(score, all, n -> closeness.getOrDefault(n.id(), 0.0));
        addRanks(score, all, words(all, question));
        return all.stream().filter(n -> score.containsKey(n.id()))
                .sorted(Comparator.comparingDouble((MemoryMapper.Row n) -> -score.get(n.id())).thenComparing(MemoryMapper.Row::id)).limit(count)
                .map(n -> new Found(n.id(), n.title(), n.body(), n.source(), closeness.get(n.id()))).toList();
    }

    /** 답하지 못한 질문을 적어 둔다. 무엇을 더 배워야 하는지가 여기에 쌓인다. */
    public Map<String, Boolean> addGap(String question) {
        notes.addGap(question.substring(0, Math.min(300, question.length())), LocalDateTime.now(clock));
        return Map.of("noted", true);
    }

    public List<MemoryMapper.Gap> gaps() {
        return notes.gaps();
    }

    /** 사람이 확인한 답을 새 기억으로 옮긴다. 에이전트는 스스로 기억을 바꿀 수 없다. */
    public Found learn(long gapId, String title, String body) {
        Found learned = tx.execute(s -> {
            if (notes.closeGap(gapId, "LEARNED") == 0) {
                throw BookingException.notFound("GAP_NOT_FOUND", "이미 처리한 질문입니다.");
            }
            String id = "LEARN-%02d".formatted(notes.nextLearned());
            notes.save(id, "LEARNED", title, body, "직원이 승인한 답", LocalDateTime.now(clock));
            return new Found(id, title, body, "직원이 승인한 답", null);
        });
        embedNew();
        return learned;
    }

    public void reject(long gapId) {
        notes.closeGap(gapId, "REJECTED");
    }

    public List<MemoryMapper.Row> all() {
        return notes.all();
    }

    private Map<String, Double> byMeaning(String question) {
        Map<String, Double> closeness = new HashMap<>();
        try {
            notes.near(gemini.embed(List.of(question), true).getFirst()).forEach(n -> closeness.put(n.id(), n.closeness()));
        } catch (BookingException e) {
            log.warn("질문을 숫자로 바꾸지 못해 낱말로만 찾습니다.");
        }
        return closeness;
    }

    /** 두 순위를 합칠 때 점수의 크기 대신 등수만 쓴다(reciprocal rank fusion). 0점이면 등수를 주지 않는다. */
    private static void addRanks(Map<String, Double> total, List<MemoryMapper.Row> all, ToDoubleFunction<MemoryMapper.Row> score) {
        List<MemoryMapper.Row> ranked = all.stream().filter(n -> score.applyAsDouble(n) > 0)
                .sorted(Comparator.comparingDouble((MemoryMapper.Row n) -> -score.applyAsDouble(n))).toList();
        for (int i = 0; i < ranked.size(); i++) {
            total.merge(ranked.get(i).id(), 1.0 / (10 + i), Double::sum);
        }
    }

    /** 두 글자씩 끊어 겹치는 정도를 본다. 조사가 붙어도 겹치고, 드물게 나오는 말일수록 크게 친다. */
    static ToDoubleFunction<MemoryMapper.Row> words(List<MemoryMapper.Row> all, String question) {
        Map<String, Integer> seen = new HashMap<>();
        Map<String, Set<String>> pairs = new HashMap<>();
        for (MemoryMapper.Row n : all) {
            Set<String> p = pairs(n.title() + " " + n.body());
            pairs.put(n.id(), p);
            p.forEach(x -> seen.merge(x, 1, Integer::sum));
        }
        Set<String> asked = pairs(question);
        return n -> asked.stream().filter(pairs.get(n.id())::contains).mapToDouble(x -> Math.log((all.size() + 1.0) / seen.get(x))).sum();
    }

    private static Set<String> pairs(String text) {
        Set<String> pairs = new HashSet<>();
        for (String word : text.toLowerCase().split("[^\\p{L}\\p{N}]+")) {
            for (int i = 0; i + 2 <= word.length(); i++) {
                pairs.add(word.substring(i, i + 2));
            }
        }
        return pairs;
    }
}

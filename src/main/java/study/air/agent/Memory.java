package study.air.agent;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.common.BookingException;

/**
 * 에이전트의 기억. 아마데우스 명세와 국내 규정에서 뽑은 규칙 노트로 시작하고, 쓰면서 모르는 질문이 나오면 적어 두었다가
 * 사람이 승인한 답만 새 기억으로 더한다.
 */
@Component
public class Memory implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(Memory.class);

    /** closeness는 질문과 뜻이 가까운 정도(1이 가장 가까움). 낱말로 찾았으면 비어 있다. */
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
        for (Note n : files) {
            try {
                notes.save(n.id(), "SPEC", n.title(), n.meaning() + " 우리 항공사: " + n.ours(), n.source() + " " + n.where(), now);
            } catch (DuplicateKeyException e) {
                // 함께 켜진 다른 서버가 방금 넣었다.
            }
        }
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

    /**
     * 뜻이 가까운 노트부터 고른다. 낱말 순서와 합쳐도 보았지만 시험 문제 32개에서 차이가 없어 단순한 쪽을 골랐다(docs/에이전트-평가.md).
     * 뜻으로 찾을 수 없으면 겹치는 낱말로 찾는데, 자주 놓치므로 열 배로 많이 꺼낸다.
     */
    public List<Found> find(String question, int count) {
        List<MemoryMapper.Near> near = byMeaning(question, count);
        Map<String, MemoryMapper.Row> all = new LinkedHashMap<>();
        notes.all().forEach(n -> all.put(n.id(), n));
        if (!near.isEmpty()) {
            return near.stream().filter(n -> all.containsKey(n.id())).map(n -> found(all.get(n.id()), n.closeness())).toList();
        }
        ToDoubleFunction<MemoryMapper.Row> score = sharedWords(all.values(), question);
        return all.values().stream().filter(n -> score.applyAsDouble(n) > 0)
                .sorted(Comparator.comparingDouble(score).reversed()).limit(count * 10L).map(n -> found(n, null)).toList();
    }

    /** 제미나이를 쓸 수 없거나 아직 숫자로 바꾼 노트가 없으면 비어 있다. */
    private List<MemoryMapper.Near> byMeaning(String question, int count) {
        try {
            return notes.near(gemini.embed(List.of(question), true).getFirst(), count);
        } catch (BookingException e) {
            log.warn("질문을 숫자로 바꾸지 못해 낱말로 찾습니다.");
            return List.of();
        }
    }

    private static Found found(MemoryMapper.Row n, Double closeness) {
        return new Found(n.id(), n.title(), n.body(), n.source(), closeness);
    }

    /** 답하지 못한 질문을 적어 둔다. 무엇을 더 배워야 하는지가 여기에 쌓인다. */
    public void addGap(String question) {
        notes.addGap(question.substring(0, Math.min(300, question.length())), LocalDateTime.now(clock));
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
            String id = "LEARN-%02d".formatted(gapId);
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

    /** 두 글자씩 끊어 겹치는 정도를 본다. 조사가 붙어도 겹치고, 드물게 나오는 말일수록 크게 친다. */
    private static ToDoubleFunction<MemoryMapper.Row> sharedWords(Collection<MemoryMapper.Row> all, String question) {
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

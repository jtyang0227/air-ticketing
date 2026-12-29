package study.air.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 노트가 옮긴 문장이 보관해 둔 자료에 정말 있는지 확인한다. 아마데우스는 원문 그대로이고, 국내 규정은 읽고 옮겨 적은 문장이다. */
class KnowledgeTest {
    private static final Path REFERENCE = Path.of("reference/amadeus");
    private static final Path KOREA = Path.of("reference/korea/disruption.md");
    private final Map<String, String> sources = new HashMap<>();

    @Test
    void 인용한_문장과_위치가_모두_원문에_있다() throws IOException {
        List<Note> notes = KnowledgeNotes.load();
        assertThat(notes).hasSizeGreaterThan(60).extracting(Note::id).doesNotHaveDuplicates();
        for (Note note : notes) {
            assertThat(note.quotes()).as(note.id()).isNotEmpty();
            String original = source(note.source());
            for (String quote : note.quotes()) {
                assertThat(original.contains(plain(quote))).as("%s의 인용: %s", note.id(), quote).isTrue();
            }
            String place = note.where().replaceFirst("^.*\\.(?=\\w)", "");
            assertThat(original.contains(place)).as("%s의 위치: %s", note.id(), place).isTrue();
        }
    }

    @Test
    void 원문에_없는_문장은_걸러진다() throws IOException {
        assertThat(source("faq.md").contains(plain("Tickets can be voided at any time for free."))).isFalse();
    }

    private String source(String name) throws IOException {
        String text = sources.get(name);
        if (text == null) {
            text = name.endsWith(".md") ? guide(name) : name.matches("[A-Za-z].*") ? specification(name) : regulation(name);
            sources.put(name, text);
        }
        return text;
    }

    /** 국내 규정은 한 파일에 규정마다 "## 이름"으로 나누어 적어 두었다. */
    private String regulation(String name) throws IOException {
        String text = Files.readString(KOREA);
        int from = text.indexOf("\n## " + name + "\n");
        assertThat(from).as(name).isPositive();
        int to = text.indexOf("\n## ", from + 1);
        return plain(text.substring(from, to < 0 ? text.length() : to));
    }

    private String guide(String name) throws IOException {
        try (Stream<Path> files = Files.walk(REFERENCE.resolve("developer-guides/docs"))) {
            Path file = files.filter(p -> p.getFileName().toString().equals(name)).findFirst().orElseThrow();
            return plain(Files.readString(file).replaceAll("]\\([^)]*\\)(\\{[^}]*})?", "]"));
        }
    }

    /** 명세의 항목 이름과 설명을 모두 이어 붙인다. */
    private String specification(String name) throws IOException {
        Path file = REFERENCE.resolve("amadeus-open-api-specification/spec/json/" + name + "_swagger_specification.json");
        StringBuilder all = new StringBuilder();
        collect(JsonMapper.shared().readTree(Files.readString(file)), all);
        return plain(all.toString());
    }

    private void collect(JsonNode node, StringBuilder all) {
        if (node.isString()) {
            all.append(node.stringValue()).append('\n');
        }
        node.properties().forEach(e -> all.append(e.getKey()).append('\n'));
        node.forEach(child -> collect(child, all));
    }

    private static String plain(String text) {
        return text.replaceAll("\\*\\*|`", "").replaceAll("(?U)\\s+", " ").trim();
    }
}

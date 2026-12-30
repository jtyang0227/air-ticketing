package study.air;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/** 설명 문서가 가리키는 곳이 지금도 있는지. 코드를 고치면 줄이 밀려서, 문서를 보고 따라 하는 사람이 엉뚱한 줄을 지우게 된다. */
class DocsTest {
    private static final Pattern LINE = Pattern.compile("`((?:src|load|trial|ops)/[^`]+)` (\\d+)행(?:의|에서) `([^`]+)`");
    private static final Pattern LINK = Pattern.compile("]\\((?!https?:|#)([^)#\\s]+)");

    @Test
    void 문서가_가리키는_줄에_그_코드가_있다() throws IOException {
        List<String> wrong = new ArrayList<>();
        int seen = 0;
        for (Path doc : docs()) {
            for (Matcher m = LINE.matcher(Files.readString(doc)); m.find(); seen++) {
                List<String> lines = Files.readAllLines(Path.of(m.group(1)));
                int line = Integer.parseInt(m.group(2));
                String code = m.group(3).split("\\.\\.\\.")[0];
                if (line > lines.size() || !lines.get(line - 1).contains(code)) {
                    wrong.add("%s: %s %d행에 %s가 없음".formatted(doc, m.group(1), line, code));
                }
            }
        }
        assertThat(wrong).isEmpty();
        assertThat(seen).isGreaterThan(20);
    }

    @Test
    void 문서가_잇는_파일이_있다() throws IOException {
        List<String> wrong = new ArrayList<>();
        for (Path doc : docs()) {
            for (Matcher m = LINK.matcher(Files.readString(doc)); m.find(); ) {
                Path parent = doc.getParent() == null ? Path.of("") : doc.getParent();
                if (!Files.exists(parent.resolve(m.group(1)))) {
                    wrong.add(doc + ": " + m.group(1));
                }
            }
        }
        assertThat(wrong).isEmpty();
    }

    private static List<Path> docs() throws IOException {
        try (Stream<Path> docs = Files.list(Path.of("docs"))) {
            return Stream.concat(Stream.of(Path.of("README.md")), docs.filter(p -> p.toString().endsWith(".md")).sorted()).toList();
        }
    }
}

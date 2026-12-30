package study.air.agent;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;

import study.air.agent.Conversations.Conversation;
import study.air.agent.Conversations.Travellers;
import study.air.agent.Proposals.Proposal;
import study.air.common.BookingException;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 묻는 말에 답하고, 할 일을 제안하는 상담 에이전트.
 * 질문이 오면 기억에서 가까운 규칙을 꺼내 함께 보여 주고, 모델이 도구를 쓰겠다고 하면 대신 써서 결과를 돌려준다.
 * 모델이 쓴 답은 그대로 믿지 않고, 금액과 근거 번호가 도구나 기억에서 나온 것인지 코드로 확인한 뒤에 내보낸다.
 */
@Service
public class AirAgent {
    /** looked는 답하기 전에 쓴 도구, bookings는 이 대화에서 열린 예약번호다. */
    record Reply(String text, List<Source> sources, Proposal proposal, List<Look> looked, List<String> bookings) {
    }

    record Source(String id, String title, String body, String from) {
    }

    record Look(String tool, JsonNode arguments) {
    }

    private static final int MAX_STEPS = 8;
    private static final int MAX_CORRECTIONS = 2;
    /** 101,700원, 10만 1,700원, 9만 7천 원을 모두 읽는다. */
    private static final Pattern WON = Pattern.compile("(?:(\\d[\\d,]*)\\s*만\\s*)?(?:(\\d[\\d,]*)\\s*(천)?\\s*)?원");
    /** 모델이 근거 번호 자리에 적은 도구 이름이나 차례 숫자. */
    private static final Pattern NOT_A_NOTE = Pattern.compile("\\s?\\[[a-z0-9_, ]+]");
    private static final Pattern PLAIN_WON = Pattern.compile("(?<![\\d,])(\\d{4,12})원");
    private static final Pattern NUMBER = Pattern.compile("\\d[\\d,]*");
    private static final Pattern NOTE_ID = Pattern.compile("[A-Z]{3,5}-\\d{2,}");
    /** ZX103 같은 편명과 QNY945 같은 예약번호. */
    private static final Pattern CODE = Pattern.compile("(?<![A-Za-z0-9-])(?=[A-Z]*\\d)(?=\\d*[A-Z])[A-Z0-9]{5,6}(?![A-Za-z0-9-])");
    /** 손님이 말에 섞어 적은 전화번호, 카드 번호, 주민등록번호. */
    private static final Pattern PRIVATE_NUMBER = Pattern.compile("01\\d[- ]?\\d{3,4}[- ]?\\d{4}|(\\d{4}[- ]?){3}\\d{4}|\\d{6}-?[1-4]\\d{6}");
    /** 돈이 돌아오거나 나가는 일을 해 달라는 말과, 그 말을 듣고도 되묻는 답. */
    private static final Pattern ASKED = Pattern.compile("(무효|환불|취소|결제|돌려).*(주세요|주십시오|줘|할게요|할래요|부탁)");
    /** 좌석을 잡아 달라는 말. 잡는 데는 돈이 들지 않고 시한이 지나면 저절로 풀리므로 되물을 까닭이 없다. */
    private static final Pattern WANTS_SEATS = Pattern.compile("예약 ?(해 ?(주|줘)|할게|할래|부탁)|잡아 ?(주|줘)");
    private static final Pattern ASKS_BACK = Pattern.compile("하시겠|할까요|드릴까요|원하시면|말씀해 주|확인해 주시면");
    private static final DateTimeFormatter NOW = DateTimeFormatter.ofPattern("yyyy-MM-dd EEEE HH:mm", Locale.KOREAN);

    private static final String INSTRUCTIONS = """
            너는 가상 항공사 ZX항공의 상담원 AIR다. 지금은 %s(한국 시각)이다.

            1. 값, 남은 좌석, 환불 금액, 예약 상태, 손님이 앉을 자리는 이번 대화에서 도구로 확인한 것만 말한다. 숫자를 직접 더하거나 어림하지 않는다. 여러 명의 값은 quote_fare로, 돌려받는 돈은 quote_refund로 묻는다.
            2. %s
            3. 결제, 취소, 무효, 환불, 변경은 네가 실행할 수 없다. 손님이 해 달라고 하면 되묻지 말고 propose를 부른다. 정말 할지는 화면의 확인 단추가 묻는다. 답에는 금액과, 단추를 눌러야 끝난다는 것을 함께 적는다. propose를 부르지 않았으면 확인 단추가 있다고 말하지 않는다. 이미 했다고 말하지 않는다. 탑승 수속, 자리 바꾸기, 수속 취소, 수하물이나 자리를 더 사고 취소하는 일은 손님이 내 예약 화면에서 직접 한다. 좌석을 잡은 뒤에는 예약을 마쳤다고 하지 말고, 좌석을 잡아 두었다고 하며 예약번호와 금액과 결제 시한을 알린다.
            4. 이름, 전화번호, 생일, 카드 번호를 묻지 않는다. 탈 사람과 예약번호는 손님이 화면 왼쪽 칸에 적는다.
            5. 손님이 물은 것부터 짧게 답한다. 기억이나 도구의 글을 그대로 옮기지 말고 모든 문장을 \"습니다\"로 끝나는 존댓말로 쓴다. 금액은 101,700원처럼 숫자로 쓴다. 제목, 굵은 글씨, 표, 화살표를 쓰지 않고, HELD나 NO_SEATS 같은 코드 이름은 쉬운 말로 바꾼다.

            이 대화에서 열린 예약: %s
            탈 사람: %s
            """;
    private static final String WITH_MEMORY = "규칙은 기억에 적힌 것만 말하고, 그 문장 끝에 근거 번호를 [TKT-07]처럼 적는다. 기억의 '적용'은 우리 항공사가 그렇게 한다는 뜻이고, '참고'는 업계 이야기일 뿐 우리 항공사에는 없다는 뜻이다. "
            + "함께 온 기억으로 모자라면 look_up_rules로 한 번 더 찾는다. 그래도 없으면 짐작하지 말고 \"모르겠습니다.\"라고만 쓴다. 직원에게 전하는 일은 화면이 알아서 한다.";
    private static final String WITHOUT_MEMORY = "규칙은 아는 대로 말한다. 모르면 짐작하지 말고 \"모르겠습니다.\"라고만 쓴다. 직원에게 전하는 일은 화면이 알아서 한다.";
    private static final String UNKNOWN = "모르겠습니다";
    /** propose, quote_refund 같은 도구의 이름. 손님에게는 뜻이 없는 말이다. */
    private static final Pattern TOOL_NAME = Pattern.compile("\\b(propose|[a-z]+(_[a-z]+)+)\\b");
    /** 시킨 대로 "모르겠습니다"라고 하지 않고 돌려 말하는 모델도 있다. 예약번호를 넣어 달라는 말은 모른다는 뜻이 아니다. */
    private static final Pattern SOUNDS_UNKNOWN = Pattern.compile("(?s)(?!.*예약번호).*((정보|내용|규칙|규정)[이가은는]? 없|답(변)?[을를]? ?드릴 수 없|(알|확인할) 수 없습니다).*");
    /** 무엇이 되고 안 되는지 잘라 말하는 문장. 예약번호를 넣어 달라는 말과 도와주겠다는 말은 규칙이 아니다. */
    private static final Pattern STATES_RULE = Pattern.compile("(?s)(?!.*(예약번호|도와)).*(수 (있|없)습니다|야 합니다|(필요|가능)합니다|어렵습니다|됩니다|않습니다).*");
    private static final String NO_NOTE = "규칙을 말하면서 근거 번호를 적지 않았다. 기억에 있는 규칙이면 번호를 적고, 항공편이나 예약 이야기면 도구로 다시 확인해라. 둘 다 아니면 지어내지 말고 \"모르겠습니다.\"라고만 써라.";
    /** 이름과 연락처를 대화에 적어 달라는 문장. 화면의 칸에 적으면 우리 서버에만 남지만, 대화에 적으면 AI 회사로 간다. */
    private static final Pattern ASKS_PRIVATE = Pattern.compile("(?:^|[.\\n])(?![^.\\n]*(?:화면|칸))[^.\\n]*(성함|이름|생년월일|생일|전화번호|연락처)[^.\\n]*(알려|말씀|적어|입력)");
    private static final String REJECTED = "[화면 알림] 방금 답은 손님에게 보내지 않았다. ";
    private static final String GIVE_UP = "금액이나 근거를 확인하지 못해 답을 멈췄습니다. 예약 화면에서 직접 확인해 주세요.";
    /** 답은 버려도 제안의 금액은 코드가 계산해 단추 위에 적으므로, 단추는 그대로 쓸 수 있다. */
    private static final String SEE_BUTTON = "아래에 적힌 금액을 보시고 단추를 누르시면 끝납니다.";

    private final Conversations conversations;
    private final Memory memory;
    private final Tools tools;
    private final Proposals proposals;
    private final PnrService pnrs;
    private final Gemini gemini;
    private final AgentMapper rows;
    private final AgentProperties settings;
    private final JsonMapper json;
    private final Clock clock;
    private final ArrayNode declarations;
    /** 제미나이가 느려져도 예약을 받을 자리는 남도록, 한꺼번에 답하는 수를 묶어 둔다. */
    private final Semaphore room = new Semaphore(20);

    AirAgent(Conversations conversations, Memory memory, Tools tools, Proposals proposals, PnrService pnrs, Gemini gemini, AgentMapper rows,
             AgentProperties settings, JsonMapper json, Clock clock) {
        this.conversations = conversations;
        this.memory = memory;
        this.tools = tools;
        this.proposals = proposals;
        this.pnrs = pnrs;
        this.gemini = gemini;
        this.rows = rows;
        this.settings = settings;
        this.json = json;
        this.clock = clock;
        this.declarations = Tools.declarations(json);
        if (settings.recall() == 0) {
            declarations.removeIf(d -> d.path("name").asString().equals("look_up_rules"));
        }
    }

    String start() {
        return conversations.start();
    }

    /** 손님이 화면에서 예약번호와 성을 적으면, 맞는지 확인한 뒤 이 대화에서 볼 수 있게 한다. */
    Pnr open(String id, String locator, String lastName) {
        return conversations.with(id, talk -> {
            Pnr pnr = pnrs.retrieve(locator, lastName);
            talk.bookings().put(pnr.locator(), lastName);
            conversations.save(talk);
            return pnr;
        });
    }

    void setTravellers(String id, Travellers travellers) {
        conversations.with(id, talk -> {
            conversations.save(talk.with(travellers));
            return null;
        });
    }

    Pnr confirm(String id, String token, String cardToken) {
        return conversations.with(id, talk -> {
            Pnr pnr = proposals.confirm(talk, token, cardToken);
            talk.contents().add(says("user", "[화면 알림] 손님이 확인 단추를 눌렀고, 예약 " + pnr.locator() + "의 상태는 이제 " + pnr.status() + "다."));
            conversations.saveIfPossible(talk);
            return pnr;
        });
    }

    Reply ask(String id, String question) {
        if (!room.tryAcquire()) {
            throw BookingException.unavailable("AGENT_FULL", "지금 AIR에게 묻는 분이 많습니다. 잠시 뒤에 다시 말씀해 주세요.");
        }
        try {
            return conversations.with(id, talk -> answer(talk, PRIVATE_NUMBER.matcher(question).replaceAll("(가린 번호)")));
        } finally {
            room.release();
        }
    }

    private Reply answer(Conversation talk, String question) {
        int before = talk.contents().size();
        Set<String> opened = Set.copyOf(talk.bookings().keySet());
        try {
            return think(talk, question);
        } catch (RuntimeException e) {
            // 답을 쓰다가 끊겼으면 이 질문은 없던 것으로 한다. 다만 그 전에 잡은 좌석은 그대로 있으므로 알려 준다.
            while (talk.contents().size() > before) {
                talk.contents().remove(before);
            }
            List<String> held = talk.bookings().keySet().stream().filter(b -> !opened.contains(b)).toList();
            if (held.isEmpty()) {
                throw e;
            }
            return new Reply("답을 마치지 못했지만 좌석은 잡아 두었습니다. 예약번호는 " + String.join(", ", held) + "입니다. 결제 시한은 예약 화면에서 볼 수 있습니다.",
                    List.of(), null, List.of(), List.copyOf(talk.bookings().keySet()));
        } finally {
            conversations.saveIfPossible(talk);
        }
    }

    private Reply think(Conversation talk, String question) {
        ArrayNode contents = talk.contents();
        contents.add(says("user", settings.recall() > 0 ? question + "\n\n[기억에서 찾은 규칙]\n" + recall(question) : question));
        List<Look> looked = new ArrayList<>();
        Proposal proposal = null;
        int corrections = 0;
        for (int step = 1; ; step++) {
            JsonNode content = gemini.generate(request(talk, step < MAX_STEPS));
            contents.add(content);
            ArrayNode results = json.createArrayNode();
            for (JsonNode part : content.path("parts")) {
                JsonNode call = part.path("functionCall");
                if (!call.isMissingNode()) {
                    Tools.Result result = use(call, talk);
                    looked.add(new Look(call.path("name").asString(), call.path("args")));
                    proposal = result.proposal() == null ? proposal : result.proposal();
                    ObjectNode response = results.addObject().putObject("functionResponse").put("name", call.path("name").asString());
                    if (call.has("id")) {
                        response.set("id", call.path("id"));
                    }
                    response.putObject("response").set("result", json.valueToTree(result.value()));
                }
            }
            if (!results.isEmpty()) {
                contents.addObject().put("role", "user").set("parts", results);
                continue;
            }
            String text = content.path("parts").valueStream().filter(p -> !p.path("thought").asBoolean(false)).map(p -> p.path("text").asString("")).collect(Collectors.joining()).trim();
            String wrong = mistake(text, talk, proposal);
            boolean onlyRules = proposal == null && looked.stream().allMatch(l -> l.tool().equals("look_up_rules"));
            boolean noNote = onlyRules && !NOTE_ID.matcher(text).find();
            boolean invented = wrong == null && settings.recall() > 0 && noNote && !unknown(text) && STATES_RULE.matcher(text).matches();
            if (invented) {
                wrong = NO_NOTE;
            }
            String missed = wrong != null || !ASKS_BACK.matcher(text).find() ? null : missed(question, talk, proposal, looked);
            if ((wrong != null || missed != null) && corrections < MAX_CORRECTIONS && step < MAX_STEPS) {
                corrections++;
                contents.add(says("user", REJECTED + (wrong != null ? wrong + " 확인해서 고쳐 쓰거나, 그 부분을 빼고 다시 써라." : missed)));
                continue;
            }
            if (wrong != null) {
                text = invented ? UNKNOWN + "." : proposal == null ? GIVE_UP : SEE_BUTTON;
                contents.set(contents.size() - 1, says("model", text));
            }
            text = NOT_A_NOTE.matcher(text).replaceAll("");
            text = PLAIN_WON.matcher(text).replaceAll(m -> "%,d원".formatted(number(m.group(1))));
            List<Source> sources = sources(text);
            boolean unknown = text.contains(UNKNOWN) || noNote && unknown(text);
            return new Reply(unknown ? askStaff(question, text) : text, sources, proposal, looked, List.copyOf(talk.bookings().keySet()));
        }
    }

    /** 손님이 이미 해 달라고 한 일을 하지 않고 되물었으면 무엇을 해야 하는지, 아니면 null을 돌려준다. */
    private static String missed(String question, Conversation talk, Proposal proposal, List<Look> looked) {
        if (proposal == null && ASKED.matcher(question).find()) {
            return "손님은 이미 해 달라고 했다. 어느 예약인지 분명하면 되묻지 말고 propose를 불러라. 정말 할지는 화면의 단추가 묻는다.";
        }
        if (talk.travellers() != null && WANTS_SEATS.matcher(question).find() && looked.stream().noneMatch(l -> l.tool().equals("hold_seats"))) {
            return "손님은 이미 예약해 달라고 했고 탈 사람도 적혀 있다. 편과 등급이 분명하고 좌석이 남아 있으면 되묻지 말고 hold_seats로 좌석을 잡아라. 그렇지 않으면 같은 답을 다시 써라.";
        }
        return null;
    }

    private static boolean unknown(String text) {
        return text.contains(UNKNOWN) || SOUNDS_UNKNOWN.matcher(text).matches();
    }

    /** 적어 두겠다는 말은 모델이 하지 않고, 정말로 적은 뒤에 여기서 한다. */
    private String askStaff(String question, String text) {
        memory.addGap(question);
        return (text.length() < 20 ? "제가 배운 규칙에는 없는 내용이라 답할 수 없습니다." : text) + " 직원이 답을 채우도록 적어 두었습니다.";
    }

    private Tools.Result use(JsonNode call, Conversation talk) {
        long start = System.nanoTime();
        Tools.Result result = tools.run(call.path("name").asString(), call.path("args"), talk);
        String arguments = call.has("args") ? call.path("args").toString() : "{}";
        // 결과를 적는 칸에는 4,000바이트까지만 들어간다. 한글은 한 글자가 세 바이트다.
        rows.addStep(talk.id(), cut(call.path("name").asString(), 30), cut(arguments, 1000),
                cut(json.writeValueAsString(result.value()), 4000 / 3), (System.nanoTime() - start) / 1_000_000, LocalDateTime.now(clock));
        return result;
    }

    private ObjectNode request(Conversation talk, boolean mayUseTools) {
        Travellers who = talk.travellers();
        ObjectNode request = json.createObjectNode();
        request.putObject("systemInstruction").putArray("parts").addObject().put("text", INSTRUCTIONS.formatted(LocalDateTime.now(clock).format(NOW),
                settings.recall() > 0 ? WITH_MEMORY : WITHOUT_MEMORY,
                talk.bookings().isEmpty() ? "없음" : String.join(", ", talk.bookings().keySet()),
                who == null ? "아직 적지 않음" : who.passengers().stream().map(p -> p.type().name()).collect(Collectors.joining(", "))));
        request.set("contents", talk.contents());
        request.putArray("tools").addObject().set("functionDeclarations", declarations);
        if (!mayUseTools) {
            request.putObject("toolConfig").putObject("functionCallingConfig").put("mode", "NONE");
        }
        request.putObject("generationConfig").put("temperature", 0);
        return request;
    }

    private String recall(String question) {
        return memory.find(question, settings.recall()).stream().map(n -> n.id() + " " + n.title() + ": " + n.body()).collect(Collectors.joining("\n"));
    }

    /** 답이 도구 결과, 기억, 화면에 나온 제안과 어긋나면 그 까닭을, 괜찮으면 null을 돌려준다. */
    private static String mistake(String text, Conversation talk, Proposal proposal) {
        if (text.isEmpty()) {
            return "답이 비어 있다.";
        }
        if (TOOL_NAME.matcher(NOT_A_NOTE.matcher(text).replaceAll("")).find()) {
            return "손님이 모르는 도구 이름을 답에 적었다.";
        }
        if (ASKS_PRIVATE.matcher(text).find()) {
            return "이름, 생일, 연락처를 대화에 적어 달라고 했다. 탈 사람과 예약번호는 화면 왼쪽 칸에 적어 달라고 해라.";
        }
        if (text.contains("잠시만")) {
            return "손님에게 기다리라고 했지만 다음 답은 저절로 나가지 않는다. 지금 도구를 부르고, 열린 예약이 없으면 화면 왼쪽 칸에 예약번호와 성을 적어 달라고 해라.";
        }
        if (proposal == null && text.contains("단추")) {
            return "이번 질문에서 propose를 부르지 않았으므로 화면에 확인 단추가 없다. 손님이 하겠다고 했으면 propose부터 불러라.";
        }
        if (proposal != null && proposal.amount() != 0 && !amounts(text).contains(Math.abs(proposal.amount()))) {
            return "화면에는 %s %,d원의 확인 단추가 나와 있는데 답에 그 금액이 없다.".formatted(proposal.action(), Math.abs(proposal.amount()));
        }
        String seen = talk.contents().valueStream().filter(c -> !c.path("role").asString().equals("model")).map(JsonNode::toString)
                .filter(c -> !c.contains(REJECTED)).collect(Collectors.joining("\n"));
        Set<Long> numbers = amounts(seen);
        NUMBER.matcher(seen).results().map(r -> number(r.group())).forEach(numbers::add);
        List<String> wrong = new ArrayList<>();
        amounts(text).stream().filter(a -> !numbers.contains(a)).map("%,d원"::formatted).forEach(wrong::add);
        Stream.of(NOTE_ID, CODE).flatMap(p -> p.matcher(text).results()).map(r -> r.group())
                .filter(code -> !seen.contains(code) && !talk.bookings().containsKey(code)).forEach(wrong::add);
        return wrong.isEmpty() ? null : "답에 적은 " + String.join(", ", wrong) + "은(는) 도구 결과에도 기억에도 없다.";
    }

    private static Set<Long> amounts(String text) {
        Set<Long> amounts = new HashSet<>();
        Matcher m = WON.matcher(text);
        while (m.find()) {
            if (m.group(1) != null || m.group(2) != null) {
                amounts.add(number(m.group(1)) * 10_000 + number(m.group(2)) * (m.group(3) == null ? 1 : 1_000));
            }
        }
        return amounts;
    }

    private static long number(String digits) {
        String plain = digits == null ? "0" : digits.replace(",", "");
        return plain.length() > 12 ? 0 : Long.parseLong(plain);
    }

    private List<Source> sources(String text) {
        Set<String> cited = NOTE_ID.matcher(text).results().map(r -> r.group()).collect(Collectors.toCollection(LinkedHashSet::new));
        return cited.isEmpty() ? List.of() : memory.all().stream().filter(n -> cited.contains(n.id())).map(n -> new Source(n.id(), n.title(), n.body(), n.source())).toList();
    }

    private ObjectNode says(String role, String text) {
        ObjectNode content = json.createObjectNode().put("role", role);
        content.putArray("parts").addObject().put("text", text);
        return content;
    }

    private static String cut(String text, int length) {
        return text.length() <= length ? text : text.substring(0, length);
    }
}

package vn.fpt.campusstay.service.assistant;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import vn.fpt.campusstay.common.i18n.Locales;
import vn.fpt.campusstay.config.AssistantProperties;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Role;

/**
 * The students' AI assistant (ADR-28): answers questions about using CampusStay from the user guide in
 * {@code assistant/guide_<locale>.md} and the student's own data ({@link StudentData}, read again for every question).
 * Questions about the door code get a fixed answer without the model, which could make one up. The conversation lives
 * in the client (each request sends the recent turns); nothing is stored and questions are never logged. Not
 * transactional: the model's answer can take tens of seconds.
 */
@Service
public class AssistantService {

    /**
     * A turn of the conversation sent by the client: {@code user} or {@code assistant}. An assistant turn carries the
     * {@code signature} the server returned with it; one without a valid signature was not written by the server and
     * is dropped (BE-PLT-02).
     */
    public record Turn(String role, String content, String signature) {
    }

    public record Status(boolean enabled) {
    }

    /** @param signature to send back with this answer as an assistant turn */
    public record Reply(String reply, String signature) {
    }

    /**
     * A question checked and counted, with what the model needs, made on the request thread (it reads the student's
     * data and the request's language); {@code fixed} is an answer given without the model.
     */
    public record Prepared(long userId, String locale, List<AssistantModel.Message> messages, String fixed) {
    }

    /** Where a streamed answer goes: text to show, and {@code reset} to clear it before the model is asked again. */
    public interface Stream {
        void delta(String text);

        void reset();
    }

    private static final Duration WINDOW = Duration.ofHours(1);
    private static final int MAX_TURNS = 12;
    /** Characters of conversation sent to the model, so a long chat cannot push the data out of its context. */
    private static final int MAX_HISTORY_CHARS = 6000;
    /**
     * Put just before the student's latest question: the language and the rules sit thousands of tokens of English data
     * earlier, and Qwen models drift into Chinese in long answers.
     */
    private static final Map<String, String> REMINDERS = Map.of(
            Locales.VI, "Trả lời câu hỏi tiếp theo hoàn toàn bằng tiếng Việt (không dùng tiếng Trung hay tiếng Anh, trừ "
                    + "tên riêng và trạng thái trong dữ liệu). Trả lời theo phần Dữ liệu của sinh viên trong hướng dẫn, "
                    + "không dựa vào các câu trả lời trước.",
            Locales.EN, "Answer the next question entirely in English (no Chinese). Answer from the student's data in your "
                    + "instructions, not from earlier answers.");
    /** Asked once more when an answer still holds Chinese, Japanese or Korean script. */
    private static final Map<String, String> RETRIES = Map.of(
            Locales.VI, "Câu trả lời trước có chữ tiếng Trung. Viết lại toàn bộ câu trả lời chỉ bằng tiếng Việt.",
            Locales.EN, "Your previous answer had Chinese characters. Write the whole answer again in English only.");
    private static final Pattern CJK = Pattern.compile("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]");
    /** "door code" in Vietnamese (with or without accents) and English. */
    private static final Pattern DOOR_CODE = Pattern.compile(
            "(m[aã]|m[aậ]t\\s*kh[aẩ]u|pass)\\s*(m[oở]\\s*)?(kh[oó]a\\s*)?c[uử]a|door\\s*-?\\s*(code|pin|password)|passcode");
    private static final Map<String, String> DOOR_CODE_ANSWERS = Map.of(
            Locales.VI, "Mình không xem được mã cửa phòng nên không thể cho bạn mã. Mã cửa chỉ hiện ở trang **Phòng của "
                    + "tôi** (nút \"Xem mã cửa\"). Bạn nhận mã khi đã trả tiền phòng, đã đến ngày nhận phòng và mã của "
                    + "phòng đã được nhân viên xác nhận trên khóa. Mã đổi mỗi khi có người rời phòng; đừng chia sẻ mã.",
            Locales.EN, "I cannot see door codes, so I cannot give you one. Your door code is shown only on **My Room** "
                    + "(the \"Show door code\" button). You receive it once your Balance is paid, check-in has started "
                    + "and Staff have confirmed the code on the lock. It changes whenever someone leaves the Room; do not "
                    + "share it.");

    private final AssistantModel model;
    private final StudentData data;
    private final AssistantProperties config;
    private final CurrentUser currentUser;
    private final Clock clock;
    private final Map<String, String> guides = new ConcurrentHashMap<>();
    private final JdbcClient jdbc;
    private final Semaphore answers;
    /** Signs the answers of this run of the server; after a restart older answers are simply left out. */
    private final byte[] signingKey = new byte[32];

    AssistantService(AssistantModel model, StudentData data, AssistantProperties config,
            CurrentUser currentUser, JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.model = model;
        this.data = data;
        this.config = config;
        this.currentUser = currentUser;
        this.clock = clock;
        this.answers = new Semaphore(config.maxConcurrent());
        new SecureRandom().nextBytes(signingKey);
    }

    public Status status() {
        currentUser.require(Role.STUDENT);
        return new Status(config.enabled());
    }


    /**
     * The last {@value #MAX_TURNS} turns within {@value #MAX_HISTORY_CHARS} characters, the oldest dropped first; the
     * question (the last turn) is always kept (BE-PLT-03).
     */
    static List<Turn> history(List<Turn> turns) {
        int from = turns.size() - 1;
        int chars = turns.getLast().content().length();
        while (from > 0 && turns.size() - from < MAX_TURNS
                && chars + turns.get(from - 1).content().length() <= MAX_HISTORY_CHARS) {
            from--;
            chars += turns.get(from).content().length();
        }
        return turns.subList(from, turns.size());
    }
    /** @param turns the conversation so far, ending with the student's question */
    public Reply chat(List<Turn> turns) {
        Prepared p = prepare(turns);
        return answer(p, model::chat, () -> { });
    }

    /**
     * The streamed answer (BE-PLT-26) of a {@link #prepare prepared} question, with the rules of {@link #chat}: text
     * with Chinese script is never passed on; such an answer is cleared ({@link Stream#reset}) and asked once more.
     * May run off the request thread: it only calls the model.
     */
    public Reply stream(Prepared p, Stream out) {
        if (p.fixed() != null) {
            out.delta(p.fixed());
            return answer(p, null, null);
        }
        return answer(p, messages -> {
            StringBuilder shown = new StringBuilder();
            try {
                return model.stream(messages, chunk -> {
                    if (CJK.matcher(chunk).find()) {
                        // Stop reading here: the rest is never shown, and waiting for it delayed the retry so long
                        // that the retry was cut (the student saw the answer twice, then "NetworkError").
                        throw new Drifted(shown + chunk);
                    }
                    shown.append(chunk);
                    out.delta(chunk);
                });
            } catch (Drifted d) {
                return d.text;
            }
        }, out::reset);
    }

    /** A streamed answer that slipped into Chinese script, stopped where it did; {@link #answer} asks again. */
    private static final class Drifted extends RuntimeException {
        private final String text;

        Drifted(String text) {
            super(null, null, false, false);
            this.text = text;
        }
    }

    /** Checks the conversation and the role, counts the question and builds the model's messages. */
    public Prepared prepare(List<Turn> turns) {
        AuthenticatedUser user = currentUser.require(Role.STUDENT);
        if (!config.enabled()) {
            throw OllamaAssistantModel.offline();
        }
        if (!"user".equals(turns.getLast().role())) {
            throw ApiException.badRequest("ASSISTANT_NO_QUESTION", "End the conversation with your question.");
        }
        take(user.userId());

        String question = Normalizer.normalize(turns.getLast().content(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        String locale = locale(user, question);
        if (DOOR_CODE.matcher(question).find()) {
            return new Prepared(user.userId(), locale, List.of(), DOOR_CODE_ANSWERS.get(locale));
        }

        List<AssistantModel.Message> messages = new ArrayList<>();
        messages.add(new AssistantModel.Message("system", systemPrompt(user, locale)));
        List<Turn> genuine = turns.stream()
                .filter(t -> !"assistant".equals(t.role()) || sign(user.userId(), t.content()).equals(t.signature()))
                .toList();
        history(genuine)
                .forEach(t -> messages.add(new AssistantModel.Message(t.role(), t.content().strip())));
        messages.add(messages.size() - 1, new AssistantModel.Message("system", REMINDERS.get(locale)));
        return new Prepared(user.userId(), locale, List.copyOf(messages), null);
    }

    private Reply answer(Prepared p, java.util.function.Function<List<AssistantModel.Message>, String> ask,
            Runnable onRetry) {
        if (p.fixed() != null) {
            return reply(p.userId(), p.fixed());
        }
        if (!answers.tryAcquire()) {
            throw ApiException.unavailable("ASSISTANT_BUSY", "The assistant is answering many students. Try again in a minute.");
        }
        try {
            return reply(p.userId(), written(p, ask, onRetry));
        } finally {
            answers.release();
        }
    }

    private static String written(Prepared p, java.util.function.Function<List<AssistantModel.Message>, String> ask,
            Runnable onRetry) {
        List<AssistantModel.Message> messages = new ArrayList<>(p.messages());
        String text = ask.apply(messages).strip();
        if (CJK.matcher(text).find()) {
            onRetry.run();
            messages.add(new AssistantModel.Message("assistant", text));
            messages.add(new AssistantModel.Message("system", RETRIES.get(p.locale())));
            text = ask.apply(messages).strip();
        }
        // Never shown to the student: a blank answer, or one still in the wrong script.
        if (text.isEmpty() || CJK.matcher(text).find()) {
            throw ApiException.unavailable("ASSISTANT_NO_ANSWER", "The assistant could not answer. Ask in other words.");
        }
        return text;
    }

    private Reply reply(long userId, String text) {
        return new Reply(text, sign(userId, text));
    }

    /** HMAC-SHA256 of {@code userId|answer}, Base64: an answer signed for one student is not valid for another (M6). */
    String sign(long userId, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingKey, "HmacSHA256"));
            return Base64.getEncoder().encodeToString(mac.doFinal((userId + "|" + (text == null ? "" : text.strip()))
                    .getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Counts a question against the student's hourly limit, kept in {@code ast_question} (D1) so a restart or a second
     * server does not reset it. One statement: the count and the insert see the same rows.
     */
    private void take(long userId) {
        Instant now = Instant.now(clock);
        Timestamp from = Timestamp.from(now.minus(WINDOW));
        jdbc.sql("DELETE FROM ast_question WHERE asked_at <= :from").param("from", from).update();
        int taken = jdbc.sql("""
                INSERT INTO ast_question (user_id, asked_at)
                SELECT :user, :now WHERE (SELECT count(*) FROM ast_question WHERE user_id = :user AND asked_at > :from) < :limit
                """).param("user", userId).param("now", Timestamp.from(now)).param("from", from)
                .param("limit", config.requestsPerHour()).update();
        if (taken == 0) {
            throw ApiException.tooManyRequests("ASSISTANT_LIMIT",
                    "You have asked many questions in the last hour. Try again later.");
        }
    }

    /**
     * The language the student writes in: a question with Vietnamese letters is answered in Vietnamese even on an English
     * screen (asked to answer in English, a small model mixed the two and wrote Chinese, so the student got no answer);
     * otherwise the language on screen (the web sends it with every request), else the account's.
     */
    private static String locale(AuthenticatedUser user, String question) {
        if (VIETNAMESE.matcher(question).find()) {
            return Locales.VI;
        }
        String asked = Locales.requested();
        return Locales.VI.equals(asked != null ? asked : user.locale()) ? Locales.VI : Locales.EN;
    }

    /** Letters only Vietnamese uses among the two languages (NFC, lower case). */
    private static final Pattern VIETNAMESE = Pattern.compile(
            "[ăâđêôơưàáạảãằắặẳẵầấậẩẫèéẹẻẽềếệểễìíịỉĩòóọỏõồốộổỗờớợởỡùúụủũừứựửữỳýỵỷỹ]");

    private String systemPrompt(AuthenticatedUser user, String locale) {
        LocalDate today = LocalDate.ofInstant(Instant.now(clock), TimeConfig.CAMPUS_ZONE);
        return guide(locale).replace("{name}", user.name()).replace("{today}", today.toString())
                .replace("{data}", data.read(locale));
    }

    private String guide(String locale) {
        return guides.computeIfAbsent(locale, l -> {
            try (InputStream in = new ClassPathResource("assistant/guide_" + l + ".md").getInputStream()) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }
}

package com.boaglio.ask;

import java.sql.SQLException;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.boaglio.ask.SqlWriter.GeneratedSql;

@Service
public class AskService {

    static final int MAX_QUESTION = 200;
    private static final Logger log = LoggerFactory.getLogger(AskService.class);

    /** What the page shows: an answer, or an error, a key of the messages files. The SQL and its rows stay here. */
    public record Reply(String error, String answer) {
        static Reply error(String key) {
            return new Reply(key, null);
        }
    }

    private final BlogDatabase database;
    private final SqlWriter writer;
    private final QuestionLimit limit;
    private final GroqPause pause;
    private final AtomicLong questions = new AtomicLong();

    public AskService(BlogDatabase database, SqlWriter writer, QuestionLimit limit, GroqPause pause) {
        this.database = database;
        this.writer = writer;
        this.limit = limit;
        this.pause = pause;
    }

    public Reply ask(String text, Locale locale, String address) {
        String question = text == null ? "" : text.strip().replaceAll("\\s+", " ");
        if (question.isEmpty()) {
            return Reply.error("error.empty");
        }
        if (question.length() > MAX_QUESTION) {
            return Reply.error("error.long");
        }
        if (database.isEmpty()) {
            return Reply.error("error.loading");
        }
        String key = locale.getLanguage() + ":" + question.toLowerCase(Locale.ROOT);
        var known = database.findKnown(key);
        if (known.isPresent()) {
            questions.incrementAndGet();
            return new Reply(null, known.get());
        }
        if (pause.active()) {      // before the limit: a question that nobody tries to answer doesn't count
            return Reply.error("error.pause");
        }
        if (!limit.take(address)) {
            return Reply.error("error.limit");
        }
        questions.incrementAndGet();
        return askTheModel(question, key, locale);
    }

    /** Since the app started, repeated ones too; not the empty or too long ones, nor those over a limit. */
    public long questions() {
        return questions.get();
    }

    private Reply askTheModel(String question, String key, Locale locale) {
        String sql = null;
        QueryResult result;
        try {
            GeneratedSql generated = writer.write(question);
            if (refused(generated)) {
                return Reply.error("error.impossible");
            }
            sql = generated.sql().strip();
            try {
                result = database.run(sql);
            } catch (SQLException e) {
                log.info("Query refused or wrong, trying again: {} [{}]", e.getMessage(), sql);
                generated = writer.fix(question, sql, e.getMessage());
                if (refused(generated)) {
                    return Reply.error("error.impossible");
                }
                sql = generated.sql().strip();
                result = database.run(sql);
            }
        } catch (SQLException e) {
            log.warn("No good query for \"{}\": {} [{}]", question, e.getMessage(), sql);
            return Reply.error("error.query");
        } catch (RuntimeException e) {     // Groq is down, refuses the key or its own limit is over
            if (pause.startIfLimit(e)) {
                return Reply.error("error.pause");
            }
            log.error("The model did not answer", e);
            return Reply.error("error.model");
        }
        log.debug("Query: {}", sql);      // the page doesn't show it: LOGGING_LEVEL_COM_BOAGLIO_ASK=debug does
        String answer;
        try {
            answer = writer.explain(question, result, locale);
        } catch (RuntimeException e) {
            if (pause.startIfLimit(e)) {
                return Reply.error("error.pause");
            }
            log.warn("No sentence for the answer: {}", e.toString());
            return Reply.error("error.model");
        }
        if (answer == null || answer.isBlank()) {
            log.warn("The sentence for the answer came empty");
            return Reply.error("error.model");
        }
        if (answer.length() <= 5000) {
            database.saveKnown(key, answer);
        }
        return new Reply(null, answer);
    }

    private static boolean refused(GeneratedSql generated) {
        return generated == null || !generated.possible() || generated.sql() == null || generated.sql().isBlank();
    }
}

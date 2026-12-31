package com.boaglio.ask.service;

import java.sql.SQLException;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.boaglio.ask.database.BlogDatabase;
import com.boaglio.ask.dto.GeneratedSql;
import com.boaglio.ask.dto.QueryResult;
import com.boaglio.ask.dto.Reply;
import com.boaglio.ask.groq.GroqLog;
import com.boaglio.ask.groq.GroqPause;
import com.boaglio.ask.groq.SqlWriter;

@Service
public class AskService {

    public static final int MAX_QUESTION = 200;
    private static final Logger log = LoggerFactory.getLogger(AskService.class);

    private final BlogDatabase database;
    private final SqlWriter writer;
    private final QuestionLimit limit;
    private final GroqPause pause;
    private final AtomicLong questions = new AtomicLong();
    private final AtomicLong cacheHits = new AtomicLong();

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
            cacheHits.incrementAndGet();
            log.info("Cache hit: {}", GroqLog.oneLine(question));
            return answer(known.get());
        }
        log.info("Cache miss: {}", GroqLog.oneLine(question));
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

    /** Questions answered with a saved answer, without Groq. */
    public long cacheHits() {
        return cacheHits.get();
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
                log.info("Query refused or wrong, trying again: {} [{}]", GroqLog.oneLine(e.getMessage()), GroqLog.oneLine(sql));
                generated = writer.fix(question, sql, e.getMessage());
                if (refused(generated)) {
                    return Reply.error("error.impossible");
                }
                sql = generated.sql().strip();
                result = database.run(sql);
            }
        } catch (SQLException e) {
            log.warn("No good query for \"{}\": {} [{}]", GroqLog.oneLine(question), GroqLog.oneLine(e.getMessage()), GroqLog.oneLine(sql));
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
        return answer(answer);
    }

    private Reply answer(String text) {
        return new Reply(null, AnswerLinks.parts(text, database.urls()));
    }

    private static boolean refused(GeneratedSql generated) {
        return generated == null || !generated.possible() || generated.sql() == null || generated.sql().isBlank();
    }
}

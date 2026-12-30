package com.boaglio.ask;

import java.sql.SQLException;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.boaglio.ask.BlogDatabase.Known;
import com.boaglio.ask.SqlWriter.GeneratedSql;

@Service
public class AskService {

    static final int MAX_QUESTION = 200;
    private static final Logger log = LoggerFactory.getLogger(AskService.class);

    /**
     * What the page shows: an answer, or an error, a key of the messages files. sql can come with an error too.
     * The answer may be null, when the query worked and only the sentence failed.
     */
    public record Reply(String error, String sql, QueryResult result, String answer) {
        static Reply error(String key) {
            return new Reply(key, null, null, null);
        }
    }

    private final BlogDatabase database;
    private final SqlWriter writer;
    private final QuestionLimit limit;

    public AskService(BlogDatabase database, SqlWriter writer, QuestionLimit limit) {
        this.database = database;
        this.writer = writer;
        this.limit = limit;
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
            try {
                return new Reply(null, known.get().sql(), database.run(known.get().sql()), known.get().answer());
            } catch (SQLException e) {
                log.warn("The query of a known answer failed: {}", e.getMessage());
                return Reply.error("error.query");
            }
        }
        if (!limit.take(address)) {
            return Reply.error("error.limit");
        }
        return askTheModel(question, key, locale);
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
            return new Reply("error.query", sql, null, null);
        } catch (RuntimeException e) {     // Groq is down, refuses the key or its own limit is over
            log.error("The model did not answer", e);
            return Reply.error("error.model");
        }
        String answer = null;
        try {
            answer = writer.explain(question, result, locale);
        } catch (RuntimeException e) {
            log.warn("No sentence for the answer: {}", e.toString());
        }
        if (answer != null && !answer.isBlank() && answer.length() <= 5000 && sql.length() <= 5000) {
            database.saveKnown(key, new Known(sql, answer));
        }
        return new Reply(null, sql, result, answer);
    }

    private static boolean refused(GeneratedSql generated) {
        return generated == null || !generated.possible() || generated.sql() == null || generated.sql().isBlank();
    }
}

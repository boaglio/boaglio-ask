package com.boaglio.ask.dto;

import java.util.List;

/** What the page shows: an answer, or an error, a key of the messages files. The SQL and its rows are not here. */
public record Reply(String error, List<AnswerPart> answer) {

    public static Reply error(String key) {
        return new Reply(key, null);
    }
}

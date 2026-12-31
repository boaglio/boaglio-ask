package com.boaglio.ask.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import com.boaglio.ask.dto.AnswerPart;

/** Finds the links of an answer. The model wrote it, so only an address that came from the blog becomes a link. */
final class AnswerLinks {

    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"()\\[\\]\\p{So}]+");      // So: emojis
    private static final String PUNCTUATION = ".,;:!?'*`”’";

    private AnswerLinks() {}

    static List<AnswerPart> parts(String answer, Set<String> known) {
        List<AnswerPart> parts = new ArrayList<>();
        int done = 0;
        var matcher = URL.matcher(answer);
        while (matcher.find()) {
            int end = matcher.end();
            while (PUNCTUATION.indexOf(answer.charAt(end - 1)) >= 0) {      // of the sentence, not of the address
                end--;
            }
            String text = answer.substring(matcher.start(), end);
            String url = find(text, known);
            if (url != null) {
                if (matcher.start() > done) {
                    parts.add(new AnswerPart(answer.substring(done, matcher.start()), null));
                }
                parts.add(new AnswerPart(text, url));
                done = end;
            }
        }
        if (done < answer.length()) {
            parts.add(new AnswerPart(answer.substring(done), null));
        }
        return parts;
    }

    /** The address as the blog has it; the model may add or forget the last slash. */
    private static String find(String text, Set<String> known) {
        String other = text.endsWith("/") ? text.substring(0, text.length() - 1) : text + "/";
        return known.contains(text) ? text : known.contains(other) ? other : null;
    }
}

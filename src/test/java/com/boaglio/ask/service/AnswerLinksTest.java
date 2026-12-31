package com.boaglio.ask.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.boaglio.ask.dto.AnswerPart;

class AnswerLinksTest {

    private static final Set<String> KNOWN = Set.of("https://github.com/boaglio", "https://www.linkedin.com/in/boaglio/");

    @Test
    void addressesOfTheBlogAreLinks() {
        assertThat(AnswerLinks.parts("GitHub: https://github.com/boaglio.\nLinkedIn (https://www.linkedin.com/in/boaglio)", KNOWN)).containsExactly(
                new AnswerPart("GitHub: ", null), new AnswerPart("https://github.com/boaglio", "https://github.com/boaglio"),
                new AnswerPart(".\nLinkedIn (", null),
                new AnswerPart("https://www.linkedin.com/in/boaglio", "https://www.linkedin.com/in/boaglio/"), new AnswerPart(")", null));
        assertThat(AnswerLinks.parts("https://github.com/boaglio/", KNOWN))
                .containsExactly(new AnswerPart("https://github.com/boaglio/", "https://github.com/boaglio"));
    }

    @Test
    void anEmojiAfterAnAddressIsNotPartOfIt() {
        assertThat(AnswerLinks.parts("🐙 https://github.com/boaglio🚀 ❤️", KNOWN)).containsExactly(new AnswerPart("🐙 ", null),
                new AnswerPart("https://github.com/boaglio", "https://github.com/boaglio"), new AnswerPart("🚀 ❤️", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"No address.", "https://evil.com", "https://github.com/boaglio.evil.com", "https://github.com/boaglio@evil.com",
            "https://github.com/boaglio/other", "https://github.com/boaglio?x=1", "http://github.com/boaglio", "javascript:alert(1)",
            "https://...", "<a href=\"https://evil.com\">https://evil.com</a>"})
    void theRestIsText(String answer) {
        assertThat(AnswerLinks.parts(answer, KNOWN)).containsExactly(new AnswerPart(answer, null));
    }
}

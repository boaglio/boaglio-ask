package com.boaglio.ask;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.openai.errors.OpenAIServiceException;

/**
 * After Groq says that a limit was reached, nobody calls it for the time it asks. The first question after that is the
 * test: if Groq refuses again, a new pause starts. In memory: a restart forgets the pause.
 */
@Component
public class GroqPause {

    /** When Groq doesn't say how long. */
    static final Duration DEFAULT = Duration.ofMinutes(1);
    /** Not longer, because the owner may raise the limit meanwhile. */
    static final Duration LONGEST = Duration.ofHours(1);

    private static final Logger log = LoggerFactory.getLogger(GroqPause.class);

    private final Clock clock;
    private volatile Instant until = Instant.EPOCH;

    @Autowired
    public GroqPause() {
        this(Clock.systemUTC());
    }

    GroqPause(Clock clock) {
        this.clock = clock;
    }

    public boolean active() {
        return secondsLeft() > 0;
    }

    /** Zero when questions can be asked. */
    public long secondsLeft() {
        long millis = Duration.between(clock.instant(), until).toMillis();
        return millis <= 0 ? 0 : (millis + 999) / 1000;
    }

    /** Starts a pause if the error is about a limit of Groq; false for any other error. */
    public boolean startIfLimit(Throwable error) {
        for (Throwable e = error; e != null; e = e.getCause()) {
            if (e instanceof OpenAIServiceException reply) {
                Duration pause = pauseFor(reply);
                if (pause == null) {
                    return false;
                }
                until = clock.instant().plus(pause);
                log.warn("Groq reached a limit, no calls for {} seconds: {}", pause.toSeconds(), reply.getMessage());
                return true;
            }
        }
        return false;
    }

    private static Duration pauseFor(OpenAIServiceException reply) {
        // the spending limit of the month: Groq doesn't say how long
        if (reply.code().filter("blocked_api_access"::equals).isPresent()) {
            return LONGEST;
        }
        if (reply.statusCode() != 429) {
            return null;
        }
        try {
            double seconds = Double.parseDouble(reply.headers().values("retry-after").getFirst());
            if (seconds > 0) {
                return Duration.ofSeconds((long) Math.ceil(Math.min(seconds, LONGEST.toSeconds())));
            }
        } catch (RuntimeException e) {
            log.debug("No good retry-after in the reply of Groq", e);
        }
        return DEFAULT;
    }
}

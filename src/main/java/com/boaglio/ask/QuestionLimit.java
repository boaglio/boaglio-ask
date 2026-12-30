package com.boaglio.ask;

import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Limits the calls to Groq: by address in an hour, and for everybody in a day. In memory: a restart starts again from zero. */
@Component
public class QuestionLimit {

    private final AskProperties props;
    private final Clock clock;
    private final Map<String, Integer> byAddress = new HashMap<>();
    private long hour;
    private LocalDate day;
    private int today;

    @Autowired
    public QuestionLimit(AskProperties props) {
        this(props, Clock.systemDefaultZone());
    }

    QuestionLimit(AskProperties props, Clock clock) {
        this.props = props;
        this.clock = clock;
    }

    /** Counts one question; false when the address or the day has no more. */
    public synchronized boolean take(String address) {
        long currentHour = clock.millis() / 3_600_000;
        if (currentHour != hour) {
            hour = currentHour;
            byAddress.clear();
        }
        LocalDate currentDay = LocalDate.now(clock);
        if (!currentDay.equals(day)) {
            day = currentDay;
            today = 0;
        }
        if (today >= props.questionsPerDay() || byAddress.getOrDefault(address, 0) >= props.questionsPerHour()) {
            return false;
        }
        today++;
        byAddress.merge(address, 1, Integer::sum);
        return true;
    }
}

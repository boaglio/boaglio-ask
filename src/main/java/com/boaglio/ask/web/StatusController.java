package com.boaglio.ask.web;

import java.lang.management.ManagementFactory;
import java.time.Duration;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringBootVersion;
import org.springframework.boot.info.BuildProperties;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.boaglio.ask.database.BlogDatabase;
import com.boaglio.ask.dto.Status;
import com.boaglio.ask.groq.GroqPause;
import com.boaglio.ask.groq.TokenCounter;
import com.boaglio.ask.service.AskService;

/** Public: only versions and totals, nothing about the questions, the readers or the server. */
@RestController
public class StatusController {

    private final AskService service;
    private final BlogDatabase database;
    private final TokenCounter counter;
    private final GroqPause pause;
    private final String model;
    private final String buildVersion;
    private final String springAiVersion;

    /** @param build missing when an IDE runs the app without Maven */
    public StatusController(AskService service, BlogDatabase database, TokenCounter counter, GroqPause pause,
                            @Value("${spring.ai.openai.chat.model}") String model, ObjectProvider<BuildProperties> build) {
        this.service = service;
        this.database = database;
        this.counter = counter;
        this.pause = pause;
        this.model = model;
        BuildProperties properties = build.getIfAvailable();
        buildVersion = properties == null ? "unknown" : properties.getVersion();
        springAiVersion = properties == null ? "unknown" : properties.get("springAiVersion");
    }

    @GetMapping("/v1")
    public ResponseEntity<Status> status() {
        Duration uptime = Duration.ofMillis(ManagementFactory.getRuntimeMXBean().getUptime());
        long retry = pause.secondsLeft();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Status(format(uptime), buildVersion,
                SpringBootVersion.getVersion(), springAiVersion, model, retry == 0 ? "open" : "closed", retry, service.questions(), service.cacheHits(),
                database.requests(), counter.tokens()));
    }

    static String format(Duration d) {
        return "%dd %dh %dm %ds".formatted(d.toDays(), d.toHoursPart(), d.toMinutesPart(), d.toSecondsPart());
    }
}

package com.boaglio.ask.groq;

import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.stereotype.Component;

/**
 * Logs each call to Groq: the request, and its response or error with the same number. The system prompt is long and
 * almost always the same, so it is only in debug. Never the address of the reader or the key.
 */
@Component
public class GroqLog implements CallAdvisor {

    private static final Logger log = LoggerFactory.getLogger(GroqLog.class);

    private final AtomicLong calls = new AtomicLong();

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        long call = calls.incrementAndGet();
        var messages = request.prompt().getInstructions();
        if (log.isDebugEnabled()) {
            messages.stream().filter(GroqLog::isSystem).forEach(m -> log.debug("Groq system prompt #{}: {}", call, oneLine(m.getText())));
        }
        log.info("Groq request #{}: {}", call, messages.stream().filter(m -> !isSystem(m))
                .map(m -> m.getMessageType().getValue() + ": " + oneLine(m.getText())).collect(Collectors.joining(" || ")));
        long start = System.nanoTime();
        try {
            ChatClientResponse response = chain.nextCall(request);
            logResponse(call, millisSince(start), response.chatResponse());
            return response;
        } catch (RuntimeException e) {
            log.warn("Groq error #{} ({} ms): {}", call, millisSince(start), oneLine(e.toString()));
            throw e;
        }
    }

    private static void logResponse(long call, long millis, ChatResponse response) {
        if (response == null || response.getResult() == null) {
            log.warn("Groq response #{} ({} ms): empty", call, millis);
            return;
        }
        var usage = response.getMetadata().getUsage();
        log.info("Groq response #{} ({} ms, {} tokens, {}): {}", call, millis, usage == null ? "?" : usage.getTotalTokens(),
                response.getResult().getMetadata().getFinishReason(), oneLine(response.getResult().getOutput().getText()));
    }

    private static boolean isSystem(Message message) {
        return message.getMessageType() == MessageType.SYSTEM;
    }

    private static long millisSince(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }

    /** One line for each entry: a reader or the model can't write something that looks like another entry of the log. */
    public static String oneLine(String text) {
        return text == null ? "" : text.strip().replaceAll("\\R", "\\\\n").replaceAll("\\p{Cntrl}", " ");
    }

    @Override
    public String getName() {
        return "groqLog";
    }

    @Override
    public int getOrder() {
        return 1;
    }
}

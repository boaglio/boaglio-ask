package com.boaglio.ask;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.stereotype.Component;

/**
 * Tokens used on Groq since the app started. An advisor, because it sees the reply before it becomes an object: the
 * tokens of a reply that can't be read were spent too.
 */
@Component
public class TokenCounter implements CallAdvisor {

    /** @param requests calls to Groq that were answered; one question makes two or three */
    public record Tokens(long total, long requests, long averagePerRequest) {}

    private long total;
    private long requests;

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        ChatClientResponse response = chain.nextCall(request);
        var reply = response.chatResponse();
        if (reply != null && reply.getMetadata().getUsage() != null) {
            Integer used = reply.getMetadata().getUsage().getTotalTokens();
            if (used != null && used > 0) {
                add(used);
            }
        }
        return response;
    }

    private synchronized void add(int used) {
        total += used;
        requests++;
    }

    public synchronized Tokens tokens() {
        return new Tokens(total, requests, requests == 0 ? 0 : Math.round((double) total / requests));
    }

    @Override
    public String getName() {
        return "tokenCounter";
    }

    @Override
    public int getOrder() {
        return 0;
    }
}

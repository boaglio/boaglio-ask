package com.boaglio.ask;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Copies the posts from the blog: at the start and then every ask.refresh. When the blog doesn't answer, tries again in a minute. */
@Component
public class PostsLoader {

    private static final Logger log = LoggerFactory.getLogger(PostsLoader.class);

    private final BlogDatabase database;
    private final AskProperties props;
    private final RestClient http;
    private List<BlogPost> loaded = List.of();
    private Instant next = Instant.MIN;

    public PostsLoader(BlogDatabase database, AskProperties props) {
        this.database = database;
        this.props = props;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(30));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    @Scheduled(fixedDelayString = "PT1M")
    public synchronized void refresh() {
        if (Instant.now().isBefore(next)) {
            return;
        }
        try {
            List<BlogPost> posts = http.get().uri(props.postsUrl()).retrieve().body(new ParameterizedTypeReference<>() {});
            if (posts == null || posts.isEmpty()) {
                log.warn("No posts in {}: keeping the ones of before", props.postsUrl());
                return;
            }
            if (!posts.equals(loaded)) {      // the same posts: the answers of today are still good
                database.replacePosts(posts);
                loaded = posts;
                log.info("{} posts loaded from {}", posts.size(), props.postsUrl());
            }
            next = Instant.now().plus(props.refresh());
        } catch (RuntimeException e) {
            log.warn("Could not read {}: {}", props.postsUrl(), e.toString());
        }
    }
}

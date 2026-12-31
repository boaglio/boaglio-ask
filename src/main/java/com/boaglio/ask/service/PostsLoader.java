package com.boaglio.ask.service;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.boaglio.ask.config.AskProperties;
import com.boaglio.ask.database.BlogDatabase;
import com.boaglio.ask.dto.BlogAbout;
import com.boaglio.ask.dto.BlogFavorite;
import com.boaglio.ask.dto.BlogPost;
import com.boaglio.ask.dto.BlogProject;
import com.boaglio.ask.dto.BlogTutorial;

/**
 * Copies the public data of the blog (posts, favorites, page about Fernando, projects, tutorials): at the start and then every
 * ask.refresh. Without the posts, tries again in a minute; without the others, the app works with what it has and tries
 * again in 10 minutes.
 */
@Component
public class PostsLoader {

    private static final Logger log = LoggerFactory.getLogger(PostsLoader.class);

    private static final Duration EXTRAS_RETRY = Duration.ofMinutes(10);

    private final BlogDatabase database;
    private final AskProperties props;
    private final RestClient http;
    private List<BlogPost> loaded = List.of();
    /** The last data of each address, except the posts. */
    private final Map<String, List<?>> extras = new HashMap<>();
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
            next = Instant.now().plus(refreshExtras() ? props.refresh() : EXTRAS_RETRY);
        } catch (RuntimeException e) {
            log.warn("Could not read {}: {}", props.postsUrl(), e.toString());
        }
    }

    /** All of them, also when one fails; false when one could not be read. */
    private boolean refreshExtras() {
        return refresh(props.favoritesUrl(), new ParameterizedTypeReference<List<BlogFavorite>>() {}, database::replaceFavorites)
                & refresh(props.aboutUrl(), new ParameterizedTypeReference<List<BlogAbout>>() {}, database::replaceAbout)
                & refresh(props.projectsUrl(), new ParameterizedTypeReference<List<BlogProject>>() {}, database::replaceProjects)
                & refresh(props.tutorialsUrl(), new ParameterizedTypeReference<List<BlogTutorial>>() {}, database::replaceTutorials);
    }

    private <T> boolean refresh(String url, ParameterizedTypeReference<List<T>> type, Consumer<List<T>> replace) {
        try {
            List<T> data = http.get().uri(url).retrieve().body(type);
            if (data == null || data.isEmpty()) {
                log.warn("Nothing in {}: keeping the data of before", url);
                return false;
            }
            if (!data.equals(extras.get(url))) {
                replace.accept(data);
                extras.put(url, data);
                log.info("{} items loaded from {}", data.size(), url);
            }
            return true;
        } catch (RuntimeException e) {
            log.warn("Could not read {}: {}", url, e.toString());
            return false;
        }
    }
}

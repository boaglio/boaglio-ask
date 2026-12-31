package com.boaglio.ask.service;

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

import com.boaglio.ask.config.AskProperties;
import com.boaglio.ask.database.BlogDatabase;
import com.boaglio.ask.dto.BlogFavorite;
import com.boaglio.ask.dto.BlogPost;

/**
 * Copies the posts, and the favorite series and movies, from the blog: at the start and then every ask.refresh. Without
 * the posts, tries again in a minute; without the favorites, the app works with the posts and tries again in 10 minutes.
 */
@Component
public class PostsLoader {

    private static final Logger log = LoggerFactory.getLogger(PostsLoader.class);

    private static final Duration FAVORITES_RETRY = Duration.ofMinutes(10);

    private final BlogDatabase database;
    private final AskProperties props;
    private final RestClient http;
    private List<BlogPost> loaded = List.of();
    private List<BlogFavorite> loadedFavorites = List.of();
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
            next = Instant.now().plus(refreshFavorites() ? props.refresh() : FAVORITES_RETRY);
        } catch (RuntimeException e) {
            log.warn("Could not read {}: {}", props.postsUrl(), e.toString());
        }
    }

    private boolean refreshFavorites() {
        try {
            List<BlogFavorite> favorites = http.get().uri(props.favoritesUrl()).retrieve().body(new ParameterizedTypeReference<>() {});
            if (favorites == null || favorites.isEmpty()) {
                log.warn("No series or movies in {}: keeping the ones of before", props.favoritesUrl());
                return false;
            }
            if (!favorites.equals(loadedFavorites)) {
                database.replaceFavorites(favorites);
                loadedFavorites = favorites;
                log.info("{} series and movies loaded from {}", favorites.size(), props.favoritesUrl());
            }
            return true;
        } catch (RuntimeException e) {
            log.warn("Could not read {}: {}", props.favoritesUrl(), e.toString());
            return false;
        }
    }
}

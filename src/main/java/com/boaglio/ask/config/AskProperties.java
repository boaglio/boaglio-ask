package com.boaglio.ask.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param blogUrl          public address of the blog, for the links to the posts
 * @param postsUrl         where the posts are read from (/posts.json of the blog)
 * @param favoritesUrl     where the favorite series and movies are read from (/favorites.json of the blog)
 * @param aboutUrl         where the text about Fernando is read from (/about.json of the blog)
 * @param projectsUrl      where the projects are read from (/projects.json of the blog)
 * @param tutorialsUrl     where the tutorials are read from (/tutorials.json of the blog)
 * @param refresh          time between two reads of the blog
 * @param questionsPerHour new questions that one address can ask in an hour
 * @param questionsPerDay  new questions of all the readers together in a day: the limit of the Groq bill
 */
@ConfigurationProperties("ask")
public record AskProperties(String blogUrl, String postsUrl, String favoritesUrl, String aboutUrl, String projectsUrl,
                            String tutorialsUrl, Duration refresh, int questionsPerHour, int questionsPerDay) {}

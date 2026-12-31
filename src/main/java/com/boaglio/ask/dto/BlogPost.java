package com.boaglio.ask.dto;

import java.time.LocalDate;
import java.util.List;

/** One published post, as in /posts.json of the blog. */
public record BlogPost(String lang, String path, String title, LocalDate publishedOn, int comments, int words,
                       List<Category> categories) {

    public record Category(String slug, String name) {}
}

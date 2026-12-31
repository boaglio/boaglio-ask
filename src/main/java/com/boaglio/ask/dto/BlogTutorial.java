package com.boaglio.ask.dto;

/** One tutorial, as in /tutorials.json of the blog: a page, not a post. */
public record BlogTutorial(String lang, String path, String title) {}

package com.boaglio.ask.dto;

/** A piece of an answer. @param url where it goes when it is a link, or null */
public record AnswerPart(String text, String url) {}

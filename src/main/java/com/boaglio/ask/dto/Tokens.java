package com.boaglio.ask.dto;

/**
 * Part of {@link Status}.
 *
 * @param requests calls to Groq that were answered; one question makes two or three
 */
public record Tokens(long total, long requests, long averagePerRequest) {}

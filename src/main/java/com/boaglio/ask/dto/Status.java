package com.boaglio.ask.dto;

/**
 * The JSON of /v1, which is public: the fields don't change name.
 *
 * @param cacheHits          questions answered with a saved answer, without Groq; part of questions
 * @param groqStatus         open, or closed while the app waits because Groq reached a limit
 * @param groqRetryInSeconds time until Groq can be called again; 0 when open
 */
public record Status(String uptime, String buildVersion, String springBootVersion, String springAiVersion,
                     String groqModel, String groqStatus, long groqRetryInSeconds, long questions, long cacheHits,
                     long databaseRequests, Tokens tokens) {}

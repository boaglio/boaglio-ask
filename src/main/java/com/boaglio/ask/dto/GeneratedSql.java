package com.boaglio.ask.dto;

/**
 * What the model writes: its JSON schema comes from this record.
 *
 * @param possible false when the tables cannot answer the question; then sql is empty
 */
public record GeneratedSql(boolean possible, String sql) {}

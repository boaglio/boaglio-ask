package com.boaglio.ask;

import java.util.List;

/** @param more there were more rows than the page shows */
public record QueryResult(List<String> columns, List<List<String>> rows, boolean more) {}

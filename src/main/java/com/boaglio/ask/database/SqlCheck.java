package com.boaglio.ask.database;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Refuses SQL that is not a simple SELECT on the tables of the blog. The READER user already cannot write or read files; this is
 * about queries that it could run and that would take the memory or the CPU of the server (REPEAT, recursion, big
 * joins, slow regular expressions). So it has a list of what is allowed, not of what is forbidden.
 */
final class SqlCheck {

    private static final int MAX_LENGTH = 2000;
    /** Two: H2 keeps the rows of a join in memory to sort them, and with three tables they don't fit. */
    private static final int MAX_TABLES = 2;
    private static final int MAX_SELECTS = 5;
    private static final int MAX_WILDCARDS = 16;

    /** A string, a name in quotes, a word, a number or a symbol. Comments, ";", "$$", "?" and other characters match nothing. */
    private static final Pattern TOKEN = Pattern.compile(
            "\\s+|'(?:[^']|'')*+'|\"[\\p{L}\\p{N}_ -]{1,60}\"|[\\p{L}_][\\p{L}\\p{N}_]*+|\\d++(?:\\.\\d++)?|--|/\\*|[<>!]=|<>|\\|\\||[,.()=<>+*/%-]");

    /** Words that can come before "(": keywords, and functions that are harmless with any argument. */
    private static final Set<String> BEFORE_PARENTHESIS = Set.of(
            "SELECT", "DISTINCT", "FROM", "JOIN", "ON", "USING", "WHERE", "AND", "OR", "NOT", "IN", "EXISTS", "ANY", "ALL", "LIKE",
            "BETWEEN", "CASE", "WHEN", "THEN", "ELSE", "BY", "HAVING", "OVER", "FILTER", "UNION", "EXCEPT", "INTERSECT", "AS",
            "COUNT", "SUM", "MIN", "MAX", "AVG", "MEDIAN", "ROUND", "FLOOR", "CEIL", "CEILING", "ABS", "MOD",
            "YEAR", "MONTH", "DAY", "QUARTER", "WEEK", "EXTRACT", "DAY_OF_WEEK", "DAYOFWEEK", "ISO_DAY_OF_WEEK", "DAY_OF_YEAR", "DAYNAME",
            "MONTHNAME", "DATEDIFF", "DATEADD", "DATE_TRUNC", "FORMATDATETIME",
            "LOWER", "UPPER", "LENGTH", "CHAR_LENGTH", "TRIM", "SUBSTRING", "LEFT", "RIGHT", "POSITION", "LOCATE", "CONCAT",
            "COALESCE", "NULLIF", "CAST", "VARCHAR", "DECIMAL", "NUMERIC", "GREATEST", "LEAST",
            "ROW_NUMBER", "RANK", "DENSE_RANK", "LAG", "LEAD", "FIRST_VALUE", "LAST_VALUE");

    private static final Set<String> REFUSED = Set.of("WITH", "RECURSIVE", "REGEXP", "RLIKE", "INTO", "UPDATE", "INFORMATION_SCHEMA",
            "ASKED", "VALUES", "TABLE", "CALL");

    private static final Set<String> TABLES = Set.of("POST", "POST_CATEGORY", "FAVORITE", "ABOUT", "PROJECT", "TUTORIAL");

    private SqlCheck() {}

    /** The query without the ";" that models like to put at the end. The message of the exception goes back to the model. */
    static String check(String sql) throws SQLException {
        String query = sql == null ? "" : sql.strip().replaceAll("[;\\s]+$", "");
        if (query.length() > MAX_LENGTH) {
            throw refused("the query is too long");
        }
        List<String> tokens = tokens(query);
        if (tokens.isEmpty() || !tokens.getFirst().equals("SELECT")) {
            throw refused("the query must start with SELECT");
        }
        int tables = 0;
        int selects = 0;
        int wildcards = 0;
        for (int i = 0; i < tokens.size(); i++) {
            String token = tokens.get(i);
            String next = i + 1 < tokens.size() ? tokens.get(i + 1) : "";
            if (token.startsWith("'")) {
                wildcards += (int) token.chars().filter(c -> c == '%').count();
                continue;
            }
            String name = token.startsWith("\"") ? token.substring(1, token.length() - 1).toUpperCase(Locale.ROOT) : token;
            if (REFUSED.contains(name)) {
                throw refused(name + " is not allowed");
            }
            if (token.equals("SELECT")) {
                selects++;
            }
            boolean word = token.startsWith("\"") || Character.isLetter(token.charAt(0)) || token.charAt(0) == '_';
            if (word && next.equals("(") && (token.startsWith("\"") || !BEFORE_PARENTHESIS.contains(name))) {
                throw refused("the function " + name + " is not allowed");
            }
            if (TABLES.contains(name) && !next.equals(".")) {
                tables++;
            }
        }
        if (tables > MAX_TABLES) {
            throw refused("the query can use at most " + MAX_TABLES + " tables, counting each time one is used");
        }
        if (selects > MAX_SELECTS) {
            throw refused("the query can have at most " + MAX_SELECTS + " SELECT");
        }
        if (wildcards > MAX_WILDCARDS) {
            throw refused("the query has too many % wildcards");
        }
        return query;
    }

    /** Words in upper case, strings and quoted names as they are. */
    private static List<String> tokens(String query) throws SQLException {
        List<String> tokens = new ArrayList<>();
        var matcher = TOKEN.matcher(query);
        int position = 0;
        while (position < query.length()) {
            if (!matcher.find(position) || matcher.start() != position || matcher.group().equals("--") || matcher.group().equals("/*")) {
                throw refused("only one statement, without comments or special characters, is allowed (character " + (position + 1) + ")");
            }
            String token = matcher.group();
            position = matcher.end();
            if (!token.isBlank()) {
                tokens.add(token.startsWith("'") || token.startsWith("\"") ? token : token.toUpperCase(Locale.ROOT));
            }
        }
        return tokens;
    }

    private static SQLException refused(String reason) {
        return new SQLException(reason);
    }
}

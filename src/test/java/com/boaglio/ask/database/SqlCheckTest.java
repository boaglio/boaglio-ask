package com.boaglio.ask.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SqlCheckTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT COUNT(*) AS total FROM post WHERE lang = 'pt'",
            "select p.title, p.url from post p where p.title like '%with; -- update%' order by p.words desc limit 5",
            "SELECT YEAR(p.published_on) AS post_year, COUNT(*) AS total FROM post p JOIN post_category c ON c.post_id = p.id "
                    + "WHERE p.lang = 'pt' AND c.slug IN ('java', 'spring') GROUP BY YEAR(p.published_on) ORDER BY total DESC",
            "SELECT title FROM post WHERE title = 'it''s' AND words >= 1.5 * (SELECT AVG(words) FROM post)",
            "SELECT name_pt, release_year FROM favorite WHERE type = 'movie' AND (name_pt LIKE '%robô%' OR description_pt LIKE '%robô%')",
            "SELECT text FROM about WHERE lang = 'pt' ORDER BY line",
            "SELECT title FROM tutorial WHERE lang = 'pt' AND (title LIKE '%java%' OR path LIKE '%java%') "
                    + "UNION SELECT title FROM post WHERE lang = 'pt' AND title LIKE '%java%'",
            "SELECT name_pt, description_pt FROM project",
            "SELECT title AS \"Título do post\" FROM post"})
    void acceptsQueriesOnThePosts(String sql) throws SQLException {
        assertThat(SqlCheck.check(sql)).isEqualTo(sql);
    }

    @Test
    void removesTheLastSemicolon() throws SQLException {
        assertThat(SqlCheck.check(" SELECT 1 ;\n")).isEqualTo("SELECT 1");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "DELETE FROM post", "SELECT 1; DROP TABLE post", "SELECT 1 -- x", "SELECT /* ' */ 1 /* ' */",
            "SELECT REPEAT('x', 1000000000)", "SELECT \"REPEAT\"('x', 1000000000)", "SELECT RPAD('x', 100000000)",
            "SELECT CAST('x' AS CHAR(100000000))", "SELECT * FROM SYSTEM_RANGE(1, 1000000000)", "SELECT FILE_READ('/etc/passwd')",
            "SELECT * FROM CSVREAD('/etc/passwd')", "SELECT * FROM (WITH RECURSIVE t(n) AS (SELECT 1) SELECT n FROM t)",
            "SELECT * FROM INFORMATION_SCHEMA.USERS", "SELECT * FROM \"INFORMATION_SCHEMA\".USERS", "SELECT * FROM asked",
            "SELECT * FROM post WHERE title REGEXP '(a+)+$'", "SELECT * FROM post WHERE REGEXP_LIKE(title, '(a+)+$')",
            "SELECT * FROM post a, post b, post c", "SELECT * FROM post a, post b, favorite c", "SELECT * FROM post a, post b, about c", "SELECT * FROM project a, tutorial b, tutorial c",
            "SELECT 1 UNION SELECT 2 UNION SELECT 3 UNION SELECT 4 UNION SELECT 5 UNION SELECT 6", "SELECT $$x$$", "SELECT 'x", "SELECT ?", "SELECT `title` FROM post",
            "SELECT 1 FROM post WHERE title LIKE '%a%a%a%a%a%a%a%a%a%a%a%a%a%a%a%a%'"})
    void refusesEverythingElse(String sql) {
        assertThatThrownBy(() -> SqlCheck.check(sql)).isInstanceOf(SQLException.class);
    }
}

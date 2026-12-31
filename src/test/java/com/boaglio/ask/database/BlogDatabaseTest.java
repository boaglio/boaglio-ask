package com.boaglio.ask.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.util.ReflectionTestUtils;

import com.boaglio.ask.config.AskProperties;
import com.boaglio.ask.dto.BlogAbout;
import com.boaglio.ask.dto.BlogFavorite;
import com.boaglio.ask.dto.BlogPost;
import com.boaglio.ask.dto.BlogProject;
import com.boaglio.ask.dto.BlogTutorial;

class BlogDatabaseTest {

    static final AskProperties PROPS = new AskProperties("https://boaglio.com", "", "", "", "", "", Duration.ofHours(1), 2, 3);
    static final BlogFavorite HER = new BlogFavorite("movie", 2013, "2013", "Ela", "Her", "Um sistema operacional.", "An operating system.");
    Instant now = Instant.parse("2026-12-30T23:59:00Z");
    final BlogDatabase database = new BlogDatabase(PROPS, new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    });

    static BlogPost post(String lang, String title, int year, BlogPost.Category... categories) {
        return new BlogPost(lang, "/" + year + "/" + title.length() + "/", title, LocalDate.of(year, 3, 1), 2, 100, List.of(categories));
    }

    @Test
    void queriesReadTheCopyOfThePosts() throws Exception {
        var java = new BlogPost.Category("java", "Java");
        database.replacePosts(List.of(post("pt", "Olá Java", 2010, java), post("pt", "Oracle", 2011), post("en", "Hello Java", 2010, java)));

        assertThat(database.countPosts()).isEqualTo(2);
        assertThat(database.categories()).containsExactly("java (Java)");
        var result = database.run("SELECT p.title, p.url FROM post p JOIN post_category c ON c.post_id = p.id WHERE p.lang = 'pt' AND p.title LIKE '%java%'");
        assertThat(result.columns()).containsExactly("title", "url");
        assertThat(result.rows()).containsExactly(List.of("Olá Java", "https://boaglio.com/2010/8/"));
        assertThat(result.more()).isFalse();
    }

    @Test
    void stopsAtTheMaximumOfRows() throws Exception {
        database.replacePosts(IntStream.range(0, 50).mapToObj(i -> post("pt", "x", 2010)).toList());
        assertThat(database.run("SELECT * FROM post").more()).isFalse();
        database.replacePosts(IntStream.range(0, 51).mapToObj(i -> post("pt", "x", 2010)).toList());
        assertThat(database.run("SELECT * FROM post").more()).isTrue();
        assertThat(database.run("SELECT * FROM post").rows()).hasSize(BlogDatabase.MAX_ROWS);
    }

    /** Without SqlCheck: the second protection has to work by itself. */
    @Test
    void theReaderCannotWriteNorReadFiles() throws Exception {
        String url = (String) ReflectionTestUtils.getField(database, "url");
        String password = (String) ReflectionTestUtils.getField(database, "readerPassword");
        try (var connection = DriverManager.getConnection(url, "READER", password); var statement = connection.createStatement()) {
            for (String sql : List.of("DELETE FROM post", "DELETE FROM favorite", "DELETE FROM about", "DELETE FROM project", "DELETE FROM tutorial", "DROP TABLE post", "CREATE TABLE x (a INT)", "SELECT * FROM asked",
                    "SELECT FILE_READ('/etc/hostname')", "SELECT * FROM CSVREAD('/etc/hostname')", "SHUTDOWN",
                    "CREATE ALIAS x FOR 'java.lang.System.exit'", "SCRIPT TO '" + System.getProperty("java.io.tmpdir") + "/x.sql'")) {
                assertThatThrownBy(() -> statement.execute(sql)).as(sql).isInstanceOf(SQLException.class);
            }
        }
    }

    /** The biggest join that SqlCheck accepts, with more posts than the blog has: slow is fine, losing the database is not. */
    @Test
    void theBiggestJoinDoesNotLoseTheDatabase() throws Exception {
        database.replacePosts(IntStream.range(0, 800).mapToObj(i -> post("pt", "title " + i, 2010)).toList());
        long start = System.nanoTime();
        try {
            database.run("SELECT a.title, b.title FROM post a, post b ORDER BY a.words * b.words, a.title || b.title");
        } catch (SQLException e) {
            assertThat(e.getMessage()).contains("timed out");
        }
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
        assertThat(database.countPosts()).isEqualTo(800);
    }

    /** SHUTDOWN does what H2 does by itself when a query uses all the memory. */
    @Test
    void aLostDatabaseComesBack() throws Exception {
        database.replacePosts(List.of(post("pt", "x", 2010)));
        database.replaceFavorites(List.of(HER));
        database.replaceAbout(List.of(new BlogAbout("pt", "Um"), new BlogAbout("pt", "Dois"), new BlogAbout("en", "One")));
        database.replaceProjects(List.of(new BlogProject("Mapa", "Map", "Um mapa", "A map")));
        database.replaceTutorials(List.of(new BlogTutorial("pt", "/oracle/x/", "Qual Linux usar")));
        ((JdbcClient) ReflectionTestUtils.getField(database, "jdbc")).sql("SHUTDOWN IMMEDIATELY").update();
        assertThatThrownBy(() -> database.run("SELECT * FROM post")).isInstanceOf(SQLException.class);
        assertThat(database.run("SELECT * FROM post").rows()).hasSize(1);
        assertThat(database.run("SELECT name_en FROM favorite WHERE description_pt LIKE '%SISTEMA%'").rows()).containsExactly(List.of("Her"));
        assertThat(database.run("SELECT text FROM about WHERE lang = 'pt' ORDER BY line").rows()).containsExactly(List.of("Um"), List.of("Dois"));
        assertThat(database.run("SELECT name_pt FROM project").rows()).containsExactly(List.of("Mapa"));
        assertThat(database.run("SELECT title FROM tutorial WHERE path LIKE '%ORACLE%' UNION SELECT title FROM post WHERE title LIKE '%oracle%'").rows())
                .containsExactly(List.of("Qual Linux usar"));
    }

    @Test
    void knownAnswersAreForgottenAtMidnight() {
        database.saveKnown("pt:x", "um");
        assertThat(database.findKnown("pt:x")).contains("um");
        now = now.plusSeconds(60);
        assertThat(database.findKnown("pt:x")).isEmpty();
    }

    @Test
    void knownAnswersAreForgottenWithNewPosts() {
        database.saveKnown("pt:x", "um");
        database.saveKnown("pt:x", "dois");
        assertThat(database.findKnown("pt:x")).contains("dois");
        database.replacePosts(List.of(post("pt", "x", 2010)));
        assertThat(database.findKnown("pt:x")).isEmpty();
        database.saveKnown("pt:x", "três");
        database.replaceFavorites(List.of(HER));
        assertThat(database.findKnown("pt:x")).isEmpty();
    }
}

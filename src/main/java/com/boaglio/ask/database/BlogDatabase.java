package com.boaglio.ask.database;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.boaglio.ask.config.AskProperties;
import com.boaglio.ask.dto.BlogAbout;
import com.boaglio.ask.dto.BlogFavorite;
import com.boaglio.ask.dto.BlogPost;
import com.boaglio.ask.dto.BlogProject;
import com.boaglio.ask.dto.BlogTutorial;
import com.boaglio.ask.dto.QueryResult;

/**
 * H2 in memory, with a copy of the public data of the blog. The app writes as the owner of the database; the SQL
 * written by the model runs as READER, a user that can only SELECT from the tables of that copy.
 */
@Component
public class BlogDatabase {

    /** Also part of the prompt: the model sees exactly the tables that exist. */
    public static final String SCHEMA = """
            CREATE TABLE post (
                id           INT PRIMARY KEY,
                lang         VARCHAR(5) NOT NULL,             -- 'pt' = original post, 'en' = English translation of an original
                title        VARCHAR_IGNORECASE(500) NOT NULL,
                url          VARCHAR(700) NOT NULL,
                published_on DATE NOT NULL,
                comments     INT NOT NULL,                    -- number of comments
                words        INT NOT NULL                     -- length of the text, in words
            );
            CREATE TABLE post_category (                      -- a post can have many categories, or none
                post_id INT NOT NULL,                         -- post.id
                slug    VARCHAR(200) NOT NULL,
                name    VARCHAR_IGNORECASE(200) NOT NULL
            );
            CREATE TABLE favorite (                           -- tech movies and series that Fernando recommends; they are not posts
                type           VARCHAR(10) NOT NULL,          -- 'movie' or 'series'
                release_year   INT NOT NULL,                  -- of a series, the first year
                years          VARCHAR(100) NOT NULL,         -- '1999', '2014–2019', or '2011–' for a series that didn't end
                name_pt        VARCHAR_IGNORECASE(300) NOT NULL,
                name_en        VARCHAR_IGNORECASE(300) NOT NULL,
                description_pt VARCHAR_IGNORECASE(2000) NOT NULL,
                description_en VARCHAR_IGNORECASE(2000) NOT NULL
            );
            CREATE TABLE about (                              -- who Fernando Boaglio is: studies, work, open source contributions, books and where to buy them, links of his social networks
                lang VARCHAR(5) NOT NULL,                     -- the same text in 'pt' and in 'en'
                line INT NOT NULL,                            -- order of the lines
                text VARCHAR_IGNORECASE(5000) NOT NULL
            );
            CREATE TABLE project (                            -- projects that Fernando made: sites, a game
                name_pt        VARCHAR_IGNORECASE(300) NOT NULL,
                name_en        VARCHAR_IGNORECASE(300) NOT NULL,
                description_pt VARCHAR_IGNORECASE(2000) NOT NULL,
                description_en VARCHAR_IGNORECASE(2000) NOT NULL
            );
            CREATE TABLE tutorial (                           -- longer tutorials that are pages of the blog, not posts
                lang  VARCHAR(5) NOT NULL,                    -- 'pt' = original, 'en' = English translation of an original
                path  VARCHAR_IGNORECASE(700) NOT NULL,       -- may have the subject, such as /oracle/
                title VARCHAR_IGNORECASE(500) NOT NULL
            );
            """;
    public static final int MAX_ROWS = 50;
    private static final int TIMEOUT_SECONDS = 2;

    private static final Logger log = LoggerFactory.getLogger(BlogDatabase.class);

    private final String url = "jdbc:h2:mem:ask-" + UUID.randomUUID();
    private final String readerPassword = UUID.randomUUID().toString();
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    /** Few at a time: the memory and the CPU of a bad query are multiplied by this. */
    private final Semaphore running = new Semaphore(2);
    private final AtomicLong requests = new AtomicLong();
    private final AskProperties props;
    private final Clock clock;
    private volatile List<BlogPost> posts = List.of();
    private volatile List<BlogFavorite> favorites = List.of();
    private volatile List<BlogAbout> about = List.of();
    private volatile List<BlogProject> projects = List.of();
    private volatile List<BlogTutorial> tutorials = List.of();

    public BlogDatabase(AskProperties props, Clock clock) {
        this.props = props;
        this.clock = clock;
        // DB_CLOSE_DELAY keeps the database without connections; only the owner has the right to set it
        var owner = new DriverManagerDataSource(url + ";DB_CLOSE_DELAY=-1", "OWNER", UUID.randomUUID().toString());
        jdbc = JdbcClient.create(owner);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(owner));
        create();
    }

    private void create() {
        for (String statement : SCHEMA.replaceAll("--.*", "").split(";")) {
            if (!statement.isBlank()) {
                jdbc.sql(statement).update();
            }
        }
        jdbc.sql("CREATE TABLE asked (question VARCHAR(500) PRIMARY KEY, asked_on DATE, answer VARCHAR(5000))").update();
        jdbc.sql("CREATE USER reader PASSWORD '" + readerPassword + "'").update();
        jdbc.sql("GRANT SELECT ON post, post_category, favorite, about, project, tutorial TO reader").update();
    }

    /** Replaces all the posts; a query that runs meanwhile still sees the old ones. */
    public synchronized void replacePosts(List<BlogPost> posts) {
        this.posts = posts;
        transaction.executeWithoutResult(status -> {
            jdbc.sql("DELETE FROM asked").update();
            jdbc.sql("DELETE FROM post_category").update();
            jdbc.sql("DELETE FROM post").update();
            int id = 0;
            for (BlogPost p : posts) {
                id++;
                jdbc.sql("INSERT INTO post VALUES (?, ?, ?, ?, ?, ?, ?)")
                        .params(id, p.lang(), p.title(), props.blogUrl() + p.path(), p.publishedOn(), p.comments(), p.words()).update();
                for (var c : p.categories()) {
                    jdbc.sql("INSERT INTO post_category VALUES (?, ?, ?)").params(id, c.slug(), c.name()).update();
                }
            }
        });
    }

    public synchronized void replaceFavorites(List<BlogFavorite> favorites) {
        this.favorites = favorites;
        transaction.executeWithoutResult(status -> {
            jdbc.sql("DELETE FROM asked").update();
            jdbc.sql("DELETE FROM favorite").update();
            for (BlogFavorite f : favorites) {
                jdbc.sql("INSERT INTO favorite VALUES (?, ?, ?, ?, ?, ?, ?)").params(f.type(), f.year(), f.years(), f.namePt(),
                        f.nameEn(), f.descriptionPt(), f.descriptionEn()).update();
            }
        });
    }

    public synchronized void replaceAbout(List<BlogAbout> about) {
        this.about = about;
        transaction.executeWithoutResult(status -> {
            jdbc.sql("DELETE FROM asked").update();
            jdbc.sql("DELETE FROM about").update();
            int line = 0;
            for (BlogAbout a : about) {
                line++;
                jdbc.sql("INSERT INTO about VALUES (?, ?, ?)").params(a.lang(), line, a.text()).update();
            }
        });
    }

    public synchronized void replaceProjects(List<BlogProject> projects) {
        this.projects = projects;
        transaction.executeWithoutResult(status -> {
            jdbc.sql("DELETE FROM asked").update();
            jdbc.sql("DELETE FROM project").update();
            for (BlogProject p : projects) {
                jdbc.sql("INSERT INTO project VALUES (?, ?, ?, ?)")
                        .params(p.namePt(), p.nameEn(), p.descriptionPt(), p.descriptionEn()).update();
            }
        });
    }

    public synchronized void replaceTutorials(List<BlogTutorial> tutorials) {
        this.tutorials = tutorials;
        transaction.executeWithoutResult(status -> {
            jdbc.sql("DELETE FROM asked").update();
            jdbc.sql("DELETE FROM tutorial").update();
            for (BlogTutorial t : tutorials) {
                jdbc.sql("INSERT INTO tutorial VALUES (?, ?, ?)").params(t.lang(), t.path(), t.title()).update();
            }
        });
    }

    public boolean isEmpty() {
        return countPosts() == 0;
    }

    /** Originals only: a translation is the same post again. */
    public int countPosts() {
        return jdbc.sql("SELECT COUNT(*) FROM post WHERE lang = 'pt'").query(Integer.class).single();
    }

    /** "slug (Name)" of the categories of the originals, for the prompt. */
    public List<String> categories() {
        return jdbc.sql("""
                SELECT c.slug || ' (' || MIN(c.name) || ')' FROM post_category c JOIN post p ON p.id = c.post_id
                WHERE p.lang = 'pt' GROUP BY c.slug ORDER BY c.slug""").query(String.class).list();
    }

    /** Queries of the model that ran since the app started, with or without an error; not the ones of the app itself. */
    public long requests() {
        return requests.get();
    }

    /** The addresses that the blog sent: of the posts, and in the lines about Fernando. */
    public Set<String> urls() {
        return Stream.concat(posts.stream().map(p -> props.blogUrl() + p.path()),
                about.stream().flatMap(a -> Stream.of(a.text().split("\\s+"))).filter(w -> w.matches("https?://.+")))
                .collect(Collectors.toSet());
    }

    /** Runs a query of the model, after {@link SqlCheck}. */
    public QueryResult run(String sql) throws SQLException {
        String checked = SqlCheck.check(sql);
        if (!acquire()) {
            throw new SQLException("too many queries at the same time");
        }
        requests.incrementAndGet();
        try (Connection connection = DriverManager.getConnection(url + ";IFEXISTS=TRUE", "READER", readerPassword);
             var statement = connection.createStatement()) {
            statement.setQueryTimeout(TIMEOUT_SECONDS);
            statement.setMaxRows(MAX_ROWS + 1);
            try (var rs = statement.executeQuery(checked)) {
                int columns = rs.getMetaData().getColumnCount();
                List<String> names = new ArrayList<>();
                for (int i = 1; i <= columns; i++) {
                    names.add(rs.getMetaData().getColumnLabel(i).toLowerCase());
                }
                List<List<String>> rows = new ArrayList<>();
                while (rs.next() && rows.size() < MAX_ROWS) {
                    List<String> row = new ArrayList<>();
                    for (int i = 1; i <= columns; i++) {
                        String value = rs.getString(i);
                        row.add(value == null ? "" : value);
                    }
                    rows.add(row);
                }
                return new QueryResult(names, rows, rows.size() == MAX_ROWS && !rs.isAfterLast());
            }
        } catch (SQLException e) {
            restoreIfLost();
            throw e;
        } finally {
            running.release();
        }
    }

    /**
     * H2 closes the database when a query uses all the memory, and a database in memory is then gone. SqlCheck should
     * not let such a query pass; if one does, the tables come back from the data already loaded.
     */
    private synchronized void restoreIfLost() {
        boolean lost = jdbc.sql("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'POST'")
                .query(Integer.class).single() == 0;
        if (lost) {
            log.error("The database was lost, probably because a query used all the memory: creating it again");
            create();
            replacePosts(posts);
            replaceFavorites(favorites);
            replaceAbout(about);
            replaceProjects(projects);
            replaceTutorials(tutorials);
        }
    }

    private boolean acquire() {
        try {
            return running.tryAcquire(2L * TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Answer already given, only from today: "this year" or "last month" change with the date. */
    public Optional<String> findKnown(String question) {
        return jdbc.sql("SELECT answer FROM asked WHERE question = ? AND asked_on = ?")
                .params(question, LocalDate.now(clock)).query(String.class).optional();
    }

    public void saveKnown(String question, String answer) {
        jdbc.sql("DELETE FROM asked WHERE asked_on <> ?").param(LocalDate.now(clock)).update();
        jdbc.sql("MERGE INTO asked VALUES (?, ?, ?)").params(question, LocalDate.now(clock), answer).update();
    }
}

package com.boaglio.ask;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import com.boaglio.ask.database.BlogDatabase;
import com.boaglio.ask.groq.GroqPause;
import com.boaglio.ask.service.PostsLoader;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The whole app with a local server in place of the blog and of Groq: the JSON of both goes through the real clients. */
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class AskApplicationTests {

    static final JsonMapper JSON = new JsonMapper();
    static final String POSTS = """
            [{"lang":"pt","path":"/2010/12/05/ola/","title":"Olá <Java>","publishedOn":"2010-12-05","comments":3,"words":120,
              "categories":[{"slug":"java","name":"Java"}]},
             {"lang":"en","path":"/en/2010/12/05/hello/","title":"Hello Java","publishedOn":"2010-12-05","comments":0,"words":110,
              "categories":[{"slug":"java","name":"Java"}]}]""";
    static final String FAVORITES = """
            [{"type":"movie","year":2013,"years":"2013","namePt":"Ela","nameEn":"Her",
              "descriptionPt":"Um sistema operacional.","descriptionEn":"An operating system."}]""";
    static final String ABOUT = """
            [{"lang":"pt","text":"Bacharel pela UNESP."},{"lang":"pt","text":"2026 - Spring AI"},{"lang":"pt","text":"Comprar o livro Spring AI: Casa do Código https://shop/spring-ai"},{"lang":"pt","text":"GitHub: https://github.com/boaglio"},{"lang":"en","text":"Bachelor from UNESP."}]""";
    static final String PROJECTS = """
            [{"namePt":"Mapa","nameEn":"Map","descriptionPt":"Um mapa.","descriptionEn":"A map of the family."}]""";
    static final String TUTORIALS = """
            [{"lang":"pt","path":"/oracle/howto/","title":"Oracle no Linux"},{"lang":"en","path":"/en/oracle/howto/","title":"Oracle on Linux"}]""";
    static final Queue<String> replies = new ConcurrentLinkedQueue<>();
    static final List<JsonNode> requests = new CopyOnWriteArrayList<>();
    static volatile boolean limitReached;
    static final HttpServer server = server();

    /** Stopped: a new day forgets the saved answers and a new hour the limit, also in the middle of a test. */
    @TestConfiguration
    static class StoppedClock {
        @Bean
        @Primary
        Clock stoppedClock() {
            return Clock.fixed(Instant.parse("2026-12-30T10:00:00Z"), ZoneOffset.UTC);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired PostsLoader loader;
    @Autowired BlogDatabase database;
    @Autowired GroqPause pause;

    static HttpServer server() {
        try {
            var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                int code = 200;
                String path = exchange.getRequestURI().getPath();
                String body = switch (path) {
                    case "/favorites.json" -> FAVORITES;
                    case "/about.json" -> ABOUT;
                    case "/projects.json" -> PROJECTS;
                    case "/tutorials.json" -> TUTORIALS;
                    default -> POSTS;
                };
                if (!path.endsWith(".json")) {
                    requests.add(JSON.readTree(exchange.getRequestBody().readAllBytes()));
                    String reply = path.equals("/openai/v1/chat/completions") ? replies.poll() : null;
                    code = reply == null ? 400 : 200;
                    body = JSON.writeValueAsString(reply == null ? Map.of("error", Map.of("message", "no reply")) : Map.of(
                            "id", "x", "object", "chat.completion", "created", 1, "model", "m", "choices", List.of(Map.of(
                                    "index", 0, "finish_reason", "stop", "message", Map.of("role", "assistant", "content", reply))),
                            "usage", Map.of("prompt_tokens", 100, "completion_tokens", 21, "total_tokens", 121)));
                }
                if (limitReached && !path.endsWith(".json")) {
                    code = 429;
                    body = "{\"error\":{\"message\":\"Rate limit reached\",\"code\":\"rate_limit_exceeded\"}}";
                    exchange.getResponseHeaders().set("Retry-After", "1500");
                    exchange.getResponseHeaders().set("X-Should-Retry", "false");      // the client would wait 8 seconds
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(code, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry registry) {
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        registry.add("spring.ai.openai.base-url", () -> url + "/openai/v1");
        registry.add("spring.ai.openai.api-key", () -> "test-key");
        registry.add("spring.ai.openai.chat.timeout", () -> "2m");      // a busy server can be slow
        registry.add("ask.posts-url", () -> url + "/posts.json");
        registry.add("ask.favorites-url", () -> url + "/favorites.json");
        registry.add("ask.about-url", () -> url + "/about.json");
        registry.add("ask.projects-url", () -> url + "/projects.json");
        registry.add("ask.tutorials-url", () -> url + "/tutorials.json");
        registry.add("ask.questions-per-hour", () -> 5);
    }

    @AfterAll
    static void stop() {
        server.stop(0);
    }

    @BeforeEach
    void setUp() {
        loader.refresh();
        replies.clear();
        requests.clear();
        limitReached = false;
        ReflectionTestUtils.setField(pause, "until", Instant.EPOCH);
    }

    /** Each test has its address, because of the limit of questions. */
    private String ask(String url, String question, String address) throws Exception {
        return mvc.perform(post(url).param("question", question).with(r -> { r.setRemoteAddr(address); return r; }))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static String sql(String sql) {
        return JSON.writeValueAsString(Map.of("possible", true, "sql", sql));
    }

    @Test
    void pagesInBothLanguages() throws Exception {
        String html = mvc.perform(get("/")).andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("default-src 'self'")))
                .andExpect(header().doesNotExist("Set-Cookie")).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("lang=\"pt-BR\"", "Pergunte ao blog", "action=\"/\"", "class=\"start\"", "Onde posso comprar os livros dele?", "não escreva dados pessoais").doesNotContain("??", "<footer");
        html = mvc.perform(get("/en/")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("lang=\"en\"", "Ask my blog", "action=\"/en/\"", "Where can I buy his books?").doesNotContain("??");
        mvc.perform(get("/en")).andExpect(redirectedUrl("/en/"));
        for (String file : List.of("/ask.css", "/ask.js", "/favicon.ico")) {
            mvc.perform(get(file)).andExpect(status().isOk());
        }
    }

    @Test
    void answersWithoutShowingTheSqlOrTheRows() throws Exception {
        replies.add(sql("SELECT title, url FROM post WHERE lang = 'pt';"));
        replies.add("O post é <b>Olá</b>.");
        String html = ask("/", "Qual {post} existe?", "10.0.0.1");

        assertThat(html).contains("O post é &lt;b&gt;Olá&lt;/b&gt;.", "class=\"question\">Qual {post} existe?").doesNotContain("SELECT", "Olá &lt;Java&gt;", "/2010/12/05/ola/", "class=\"start\"");

        // what Groq needs: the model, and a schema that it can follow in strict mode
        JsonNode first = requests.getFirst();
        assertThat(first.at("/model").asString()).isEqualTo("openai/gpt-oss-120b");
        assertThat(first.at("/response_format/type").asString()).isEqualTo("json_schema");
        assertThat(first.at("/response_format/json_schema/strict").asBoolean()).isTrue();
        JsonNode schema = first.at("/response_format/json_schema/schema");
        assertThat(schema.at("/additionalProperties").asBoolean(true)).isFalse();
        assertThat(schema.at("/required").toString()).contains("possible", "sql");
        assertThat(first.at("/messages/0/content").toString()).contains("CREATE TABLE post", "java (Java)", "LIKE '%docker%'");
        assertThat(first.at("/messages/1/content").toString()).contains("Qual {post} existe?");
        assertThat(requests.get(1).has("response_format")).isFalse();
        assertThat(requests.get(1).toString()).contains("Brazilian Portuguese", "Olá <Java>");

        // the same question again doesn't call Groq
        assertThat(ask("/", "  qual {post}   EXISTE?", "10.0.0.1")).contains("O post é");
        assertThat(requests).hasSize(2);
    }

    @Test
    void aWrongQueryGetsASecondTry() throws Exception {
        replies.add(sql("SELECT titulo FROM post"));
        replies.add(sql("SELECT title FROM post WHERE lang = 'en'"));
        replies.add("Hello Java.");
        assertThat(ask("/en/", "Which post was translated?", "10.0.0.2")).contains("Hello Java.").doesNotContain("SELECT");
        assertThat(requests.get(1).at("/messages").toString()).contains("That query failed", "TITULO");

        replies.add(sql("DROP TABLE post"));
        replies.add(sql("DELETE FROM post"));
        assertThat(ask("/en/", "Delete everything", "10.0.0.2")).contains("could not answer this question").doesNotContain("DELETE");
        assertThat(database.countPosts()).isEqualTo(1);
    }

    @Test
    void problemsHaveTheirMessages() throws Exception {
        assertThat(ask("/en/", " ", "10.0.0.3")).contains("Write a question.");
        assertThat(ask("/en/", "x".repeat(201), "10.0.0.3")).contains("too long");
        assertThat(requests).isEmpty();
        replies.add("{\"possible\":false,\"sql\":\"\"}");
        assertThat(ask("/en/", "Who won the world cup?", "10.0.0.3")).contains("answer that with the data of the blog");
        assertThat(ask("/en/", "Is Groq down?", "10.0.0.3")).contains("The AI did not answer");
        for (int i = 0; i < 3; i++) {
            ask("/en/", "Question " + i, "10.0.0.3");
        }
        assertThat(ask("/en/", "One more", "10.0.0.3")).contains("no more questions for now");
    }

    @Test
    void anAnswerWithoutTheSentenceIsAnError() throws Exception {
        replies.add(sql("SELECT COUNT(*) AS total FROM post WHERE lang = 'pt'"));
        assertThat(ask("/en/", "How many?", "10.0.0.4")).contains("The AI did not answer");
        replies.add(sql("SELECT COUNT(*) AS total FROM post WHERE lang = 'pt'"));
        replies.add("One post.");
        assertThat(ask("/en/", "How many?", "10.0.0.4")).contains("One post.").doesNotContain("role=\"alert\"");
    }

    @Test
    void thePageHidesHowItWorks() throws Exception {
        for (String url : List.of("/", "/en/")) {
            assertThat(mvc.perform(get(url)).andReturn().getResponse().getContentAsString()).doesNotContainIgnoringCase("sql")
                    .doesNotContain("H2", "banco de dados", "database");
        }
    }

    @Test
    void statusHasTheVersionsAndTheTokens() throws Exception {
        JsonNode before = readStatus();
        assertThat(before.at("/uptime").asString()).matches("\\d+d \\d+h \\d+m \\d+s");
        assertThat(before.at("/buildVersion").asString()).matches("\\d+\\.\\d+\\.\\d+.*");
        assertThat(before.at("/springBootVersion").asString()).startsWith("4.");
        assertThat(before.at("/springAiVersion").asString()).startsWith("2.");
        assertThat(before.at("/groqModel").asString()).isEqualTo("openai/gpt-oss-120b");

        replies.add(sql("SELECT COUNT(*) AS total FROM post"));
        replies.add("Two.");
        ask("/en/", "Count tokens", "10.0.0.5");
        ask("/en/", "This one fails and has no tokens", "10.0.0.5");
        ask("/en/", "count TOKENS", "10.0.0.5");      // repeated: a question, but no query and no tokens
        ask("/en/", " ", "10.0.0.5");
        JsonNode after = readStatus();
        assertThat(after.at("/questions").asLong() - before.at("/questions").asLong()).isEqualTo(3);
        assertThat(after.at("/cacheHits").asLong(-1) - before.at("/cacheHits").asLong(-1)).isEqualTo(1);
        assertThat(after.at("/databaseRequests").asLong() - before.at("/databaseRequests").asLong()).isEqualTo(1);
        assertThat(after.at("/tokens/total").asLong() - before.at("/tokens/total").asLong()).isEqualTo(242);
        assertThat(after.at("/tokens/requests").asLong() - before.at("/tokens/requests").asLong()).isEqualTo(2);
        assertThat(after.at("/tokens/averagePerRequest").asLong()).isEqualTo(121);
    }

    @Test
    void logsTheCallsToGroq(CapturedOutput output) throws Exception {
        replies.add(sql("SELECT title FROM post WHERE lang = 'pt'"));
        replies.add("First line.\nSecond line.");
        ask("/en/", "What is in the log?", "10.0.0.8");
        ask("/en/", "And when it fails?", "10.0.0.8");

        assertThat(output.getOut()).containsPattern("Groq request #\\d+: user: What is in the log\\?")
                .containsPattern("Groq response #\\d+ \\(\\d+ ms, 121 tokens, (?i:stop)\\): \\{.*SELECT title FROM post")
                .containsPattern("Groq request #\\d+: user: Question: What is in the log\\?\\\\n\\\\nRows:\\\\ntitle\\\\nOlá")
                .contains("First line.\\nSecond line.")
                .containsPattern("Groq error #\\d+ \\(\\d+ ms\\): .*no reply")
                .doesNotContain("10.0.0.8", "test-key", "CREATE TABLE post");
    }

    @Test
    void logsIfTheAnswerWasSaved(CapturedOutput output) throws Exception {
        replies.add(sql("SELECT title FROM post WHERE lang = 'pt'"));
        replies.add("Saved.");
        ask("/en/", "Is it \u2028 saved?", "10.0.0.9");
        assertThat(output.getOut()).contains("Cache miss: Is it \\n saved?").doesNotContain("Cache hit");
        ask("/en/", "is it \u2028 SAVED?", "10.0.0.9");
        assertThat(output.getOut()).containsOnlyOnce("Cache miss").contains("Cache hit: is it \\n SAVED?").doesNotContain("10.0.0.9");
    }

    @Test
    void answersAboutTheMovies() throws Exception {
        replies.add(sql("SELECT name_pt, release_year FROM favorite WHERE type = 'movie'"));
        replies.add("O Fernando recomenda Ela.");
        assertThat(ask("/", "Quais filmes?", "10.0.0.7")).contains("O Fernando recomenda Ela.");
        assertThat(requests.getFirst().at("/messages/0/content").toString()).contains("CREATE TABLE favorite");
        assertThat(requests.get(1).toString()).contains("Ela | 2013");
    }

    @Test
    void answersWhoFernandoIs() throws Exception {
        replies.add(sql("SELECT text FROM about WHERE lang = 'en' ORDER BY line"));
        replies.add("🎓 Fernando studied at UNESP.");
        assertThat(ask("/en/", "Who is Fernando?", "10.0.0.10")).contains("🎓 Fernando studied at UNESP.");
        assertThat(requests.getFirst().at("/messages/0/content").toString()).contains("CREATE TABLE about", "who is Fernando Boaglio?");
        assertThat(requests.get(1).toString()).contains("Bachelor from UNESP.", "emojis").doesNotContain("Bacharel");
        requests.clear();
        replies.add(sql("SELECT text FROM about WHERE lang = 'pt' ORDER BY line"));
        replies.add("Na Casa do Código: https://shop/spring-ai.\nOu em https://evil.com/<b>");
        String html = ask("/", "Onde comprar o livro Spring AI?", "10.0.0.10");
        String link = "Na Casa do Código: <a href=\"https://shop/spring-ai\" target=\"_blank\" rel=\"noopener\">https://shop/spring-ai</a>.\nOu em https://evil.com/&lt;b&gt;</p>";
        assertThat(html).contains("<p class=\"reply\">" + link).doesNotContain("href=\"https://evil.com");
        assertThat(ask("/", "Onde comprar o livro Spring AI?", "10.0.0.10")).contains(link);      // the saved answer too
        assertThat(requests.getFirst().at("/messages/0/content").toString()).contains("livros", "onde comprar");
        assertThat(requests.get(1).toString()).contains("Bacharel pela UNESP.", "2026 - Spring AI", "https://shop/spring-ai", "GitHub: https://github.com/boaglio", "where to buy a book");
    }

    @Test
    void answersAboutTheProjectsAndTheTutorials() throws Exception {
        replies.add(sql("SELECT name_en, description_en FROM project"));
        replies.add("One project.");
        assertThat(ask("/en/", "Which projects?", "10.0.0.11")).contains("One project.");
        assertThat(requests.get(1).toString()).contains("Map | A map of the family.");
        requests.clear();
        replies.add(sql("SELECT title FROM tutorial WHERE lang = 'pt' UNION SELECT title FROM post WHERE lang = 'pt'"));
        replies.add("Dois tutoriais.");
        assertThat(ask("/", "Quais tutoriais?", "10.0.0.11")).contains("Dois tutoriais.");
        assertThat(requests.get(1).toString()).contains("Oracle no Linux", "Olá <Java>").doesNotContain("Oracle on Linux");
    }

    @Test
    void aLimitOfGroqStopsTheCallsForSomeTime() throws Exception {
        replies.add(sql("SELECT COUNT(*) AS total FROM post"));
        replies.add("Known answer.");
        assertThat(ask("/en/", "Before the limit", "10.0.0.6")).contains("Known answer.");
        assertThat(readStatus().at("/groqStatus").asString()).isEqualTo("open");
        assertThat(readStatus().at("/groqRetryInSeconds").asLong(-1)).isZero();

        limitReached = true;
        requests.clear();
        assertThat(ask("/en/", "Limit?", "10.0.0.6")).contains("The AI reached its limit");
        assertThat(requests).hasSize(1);
        assertThat(readStatus().at("/groqStatus").asString()).isEqualTo("closed");
        assertThat(readStatus().at("/groqRetryInSeconds").asLong()).isEqualTo(1500);

        // more than the 5 questions of an address: they don't call Groq, and don't count
        for (int i = 0; i < 6; i++) {
            assertThat(ask("/", "Pergunta " + i, "10.0.0.6")).contains("A IA chegou ao limite");
        }
        assertThat(ask("/en/", "before the limit", "10.0.0.6")).contains("Known answer.");
        assertThat(requests).hasSize(1);

        limitReached = false;
        ReflectionTestUtils.setField(pause, "until", Instant.EPOCH);
        replies.add(sql("SELECT COUNT(*) AS total FROM post"));
        replies.add("It is back.");
        assertThat(ask("/en/", "Back?", "10.0.0.6")).contains("It is back.");
        assertThat(readStatus().at("/groqStatus").asString()).isEqualTo("open");
    }

    private JsonNode readStatus() throws Exception {
        return JSON.readTree(mvc.perform(get("/v1")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")).andReturn().getResponse().getContentAsString());
    }
}

# AGENTS.md

Guide for coding agents. `README.md` explains how the app works, its protections and the deploy; this file has the
rules and the traps. When a change makes either of them wrong, update it in the same commit.

## What this is

ask.boaglio.com: a reader asks about the posts of boaglio.com, a model on Groq writes the SQL, H2 runs it, and the model
answers from the rows. The page shows only the answer. Java 25, Spring Boot 4.2, Spring AI 2.1, Thymeleaf, JdbcClient, H2 in memory.
No database on disk, no login, no Spring Security, no frontend build. This repository is public.

## Commands

```bash
mvn test                               # everything; no internet needed once Maven has the dependencies
mvn test -Dtest=SqlCheckTest           # one class
mvn spring-boot:run                    # http://localhost:8087
POSTS_URL=http://localhost:8080/posts.json mvn spring-boot:run    # with the posts of a local blog
```

Each new question on a running app calls Groq and spends the owner's money: use the tests, which have a local server in
place of Groq.

## Where things are

| Path | |
|------|-|
| `src/main/java/com/boaglio/ask/` | `AskApplication`; the packages below are in it |
| `config/` | `AskConfig` (clock, language of the URL) and `AskProperties` (settings `ask.*`) |
| `web/AskController.java` | the only page, `/` (Portuguese) and `/en/` (English) |
| `web/StatusController.java` | `/v1`: public JSON with uptime, versions, model, status of Groq, questions, cache hits, queries and tokens used on Groq |
| `web/SecurityHeaders.java` | Content-Security-Policy and other headers |
| `service/AskService.java` | the steps of a question; `README.md` has them in a diagram: change both |
| `service/AnswerLinks.java` | which addresses of an answer are links |
| `service/QuestionLimit.java` | questions by address and by day |
| `service/PostsLoader.java` | copy of the public data of the blog: `/posts.json`, `/tutorials.json`, `/projects.json`, `/favorites.json`, `/about.json` |
| `groq/SqlWriter.java` | the prompts and the calls to the model |
| `groq/GroqPause.java` | no calls to Groq for some time after it reaches a limit |
| `groq/GroqLog.java` | logs the requests to Groq and its responses |
| `groq/TokenCounter.java` | tokens used on Groq, for `/v1` |
| `database/BlogDatabase.java` | tables, the two H2 users, queries and saved answers |
| `database/SqlCheck.java` | what the SQL of the model may have |
| `dto/` | records that only carry data: `Blog*` (from the blog), `GeneratedSql` (from the model), `QueryResult`, `Reply` and `AnswerPart` (for the page), `Status` and `Tokens` (`/v1`) |
| `src/main/resources/application.yaml` | all the settings, with their environment variables |
| `src/main/resources/templates/index.html`, `static/` | the page, its CSS and its script |
| `deploy/` | script for the server, systemd service, examples of the env files |

## Rules

- **Nothing written by the model or the reader is trusted.** Keep all the layers: `SqlCheck`, the `READER` user, the
  limits of time, rows and queries at the same time, and `th:text` (never `th:utext`) in the page.
  An address in an answer is a link only if the blog sent it: `AnswerLinks`.
- **`SqlCheck` is a list of what is allowed.** Add a function only if it can't use much memory or CPU with any argument,
  and test it in `SqlCheckTest`. A new table for the model also needs its `GRANT`, and to be counted in `SqlCheck`.
- **`BlogDatabase.SCHEMA` is also part of the prompt**, comments included: the model reads them. If the rules of
  `SqlCheck` change, change the ones in `SqlWriter.rules()` too.
- **Prompts use messages, not the text methods of `ChatClient`**: those are templates, and a reader may type `{`.
- **`GROQ_MODEL` must support strict structured outputs.**
- **The `Blog*` records have the same fields as `PostData`, `TutorialData`, `ProjectData`, `FavoriteData` and `AboutData`** in `PostDataController.java` of the blog (repository `boaglio-com`).
  Only data that is already public in the blog comes here. For a new field, deploy the blog first.
- **The page doesn't mention SQL or H2**, nor show the query or its rows, also in the errors: the owner wants only the answer.
- **`/v1` is public**: nothing about questions, readers, keys or the server goes there. Its fields don't change name.
- **The log has the questions and the answers, but never the address of the reader or the keys.** Text of a reader or of the
  model is one line there: use `GroqLog.oneLine`.
- **Questions are asked only with POST**, so that crawlers don't spend anything.
- **No inline script or style**: the Content-Security-Policy blocks them. No cookies or sessions either.
- **Packages depend in one direction**: `web` → `service` → `groq` → `database` → `dto` (skipping one is fine). All
  of them can use `config`, which uses none. A test is in the package of its class.
- **Interface texts** go in both `messages.properties` (Portuguese) and `messages_en.properties`.
- Code, comments, commit messages and docs are in simple English. Comments say why, not what.

## Tests

- `AskApplicationTests`: the whole app, with a local HTTP server as the blog and Groq. `BlogDatabaseTest`: the
  protections of H2. `SqlCheckTest`, `AnswerLinksTest`, `QuestionLimitTest` and `GroqPauseTest`: unit tests.
- Time comes from the `Clock` bean, which is stopped in `AskApplicationTests`: the server can run the tests at midnight.
- Their logs are in `target/surefire-reports/*-output.txt`, not on the screen: errors there are normal, some tests make
  Groq fail on purpose.
- They don't check if the model writes good SQL: after a change in the prompts, tell the owner to try the
  examples of the page.
- They don't run JavaScript: try changes in `ask.js` in a browser. It takes `.reply` from the page that the server
  returns, and the page also has to work without it.

## Deploy

- The owner pushes and deploys. Don't commit or push unless asked.
- On the server, as root: `deploy/update-ask.sh` (`git pull` and `deploy/deploy.sh deploy`). It goes back to the previous release if the new one
  doesn't answer. After a change in `boaglio-ask.service` or in the env files, run `deploy/deploy.sh install` first; it
  never overwrites the env files.
- `deploy.sh` looks for `ask.boaglio.com` in the page to know that the app is healthy: keep that name in `index.html`.
- The Apache files are in `boaglio-com` (`deploy/apache/ask.boaglio.com*.conf`). The proxy uses port 8087, the same as
  `SERVER_PORT`, and must send only the real address in `X-Forwarded-For`: `QuestionLimit` counts by it.

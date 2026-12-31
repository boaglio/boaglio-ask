# ask.boaglio.com – Ask my blog

A reader asks a question about the posts, or the favorite tech movies and series, of [boaglio.com](https://boaglio.com), in Portuguese (`/`) or English (`/en/`). A model on Groq writes
the SQL, H2 runs it, and the model turns the rows into the answer. The page shows only the answer.
Java 25, Spring Boot 4.2, Spring AI 2.1, H2 in memory. Live at <https://ask.boaglio.com>.

## How it works

1. `PostsLoader` copies `/posts.json` and `/favorites.json` (series and movies) of the blog to H2, at the start and every hour. Only data that is already public.
2. `SqlWriter` sends the question, the tables and the categories to Groq, which answers with a `GeneratedSql` record
   (structured output). SQL that fails gets one more try, with the error.
3. `BlogDatabase` runs the SQL, and `SqlWriter` asks for the answer in words, from the rows.
4. A repeated question, on the same day and with the same posts, uses the saved answer and doesn't call Groq.

One question makes two calls to Groq, or three when the first SQL fails. To see the SQL in the log, start the app with
`LOGGING_LEVEL_COM_BOAGLIO_ASK=debug`.

## Status

`GET /v1` is public and answers in JSON:

```json
{
  "uptime": "3d 4h 12m 9s",
  "buildVersion": "0.1.0-SNAPSHOT",
  "springBootVersion": "4.2.1",
  "springAiVersion": "2.1.1",
  "groqModel": "openai/gpt-oss-120b",
  "groqStatus": "open",
  "groqRetryInSeconds": 0,
  "questions": 12,
  "databaseRequests": 10,
  "tokens": { "total": 24200, "requests": 20, "averagePerRequest": 1210 }
}
```

- `groqStatus`: `open`, or `closed` after Groq says that a limit was reached. `groqRetryInSeconds` is the time until the app
  can call it again. Other problems of Groq, such as a wrong key, don't close it.
- `questions`: accepted questions, also the repeated ones that use a saved answer; not the ones over a limit.
- `databaseRequests`: queries written by the model that ran in H2, also the ones that failed there.
- `tokens.requests`: calls to Groq, not questions.

Everything is counted in memory: a restart or a deploy starts it again.

## Protections

The SQL comes from a model that reads what a stranger typed, so nothing in it is trusted:

- `SqlCheck` accepts one `SELECT`, functions from a list, and at most two tables. A new function goes in that list, if
  it can't use much memory or CPU.
- The query runs as an H2 user that can only read the three tables with the data of the blog, for 2 seconds, with 50 rows, two at a time.
- H2 loses a database in memory when the memory ends: `BlogDatabase` creates it again from the data already loaded.
- `QuestionLimit`: questions by address in an hour and for everybody in a day. It starts again from zero with a restart.
  Set a spending limit in the Groq console too.
- `GroqPause`: when Groq says that a limit was reached, new questions get a message and don't call it for the time in its
  `retry-after` (1 minute without it, 1 hour at most or for the spending limit). Saved answers still work.

## Running

```bash
mvn test                                       # no internet needed: a local server is the blog and Groq
mvn spring-boot:run                            # http://localhost:8087, with the posts of boaglio.com
```

Add `POSTS_URL=http://localhost:8080/posts.json` to read the posts of a local blog, and `FAVORITES_URL` for its series and movies. All the settings are in
`application.yaml`; `GROQ_MODEL` must be a model with [strict structured outputs](https://console.groq.com/docs/structured-outputs).

## Production

A systemd service, `boaglio-ask`, on `127.0.0.1:8087`, behind a web server with TLS. It needs Java 25 and Maven.
On the server, as root, in the git clone:

```bash
deploy/deploy.sh install                # user, folders, service, settings
editor /etc/boaglio-ask/boaglio-ask.env # the settings: the defaults are good for ask.boaglio.com
deploy/deploy.sh deploy                 # build with tests, start, health check
```

Later only `deploy/update-ask.sh`: `git pull`, build with tests and restart. It does nothing when the last commit is
already deployed (`--force` deploys it anyway). A release that doesn't answer is replaced by the previous one;
`deploy/deploy.sh` has `rollback`, `status` and `logs` too. The script deletes nothing: old releases stay in `/opt/boaglio-ask/releases`.

The configuration of the web server is not here. Its proxy must remove `X-Forwarded-For` and `Forwarded` sent by the
browser and add the real address: `QuestionLimit` counts by it. Give it a timeout of 150 seconds, for the calls to Groq.

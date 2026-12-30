# ask.boaglio.com – Ask my blog

A reader asks a question about the posts of [boaglio.com](https://boaglio.com), in Portuguese (`/`) or English (`/en/`). A model on Groq writes
the SQL, H2 runs it, and the page shows the answer, the SQL and the rows.
Java 25, Spring Boot 4.2, Spring AI 2.1, H2 in memory. Live at <https://ask.boaglio.com>.

## How it works

1. `PostsLoader` copies `/posts.json` of the blog to H2, at the start and every hour. Only data that is already public.
2. `SqlWriter` sends the question, the tables and the categories to Groq, which answers with a `GeneratedSql` record
   (structured output). SQL that fails gets one more try, with the error.
3. `BlogDatabase` runs the SQL, and `SqlWriter` asks for one sentence about the rows.
4. A repeated question, on the same day and with the same posts, uses the saved SQL and answer and doesn't call Groq.

One question makes two calls to Groq, or three when the first SQL fails.

## Protections

The SQL comes from a model that reads what a stranger typed, so nothing in it is trusted:

- `SqlCheck` accepts one `SELECT`, functions from a list, and at most two tables. A new function goes in that list, if
  it can't use much memory or CPU.
- The query runs as an H2 user that can only read the two tables of the posts, for 2 seconds, with 50 rows, two at a time.
- H2 loses a database in memory when the memory ends: `BlogDatabase` creates it again from the posts already loaded.
- `QuestionLimit`: questions by address in an hour and for everybody in a day. It starts again from zero with a restart.
  Set a spending limit in the Groq console too.

## Running

```bash
mvn test                                       # no key and no internet needed: a local server is the blog and Groq
GROQ_API_KEY=... mvn spring-boot:run           # http://localhost:8086, with the posts of boaglio.com
```

Add `POSTS_URL=http://localhost:8080/posts.json` to read the posts of a local blog. All the settings are in
`application.yaml`; `GROQ_MODEL` must be a model with [strict structured outputs](https://console.groq.com/docs/structured-outputs).

## Production

A systemd service, `boaglio-ask`, on `127.0.0.1:8086`, behind a web server with TLS. It needs Java 25, Maven and a key
from <https://console.groq.com/keys>. On the server, as root, in the git clone:

```bash
deploy/deploy.sh install                # user, folders, service, settings
editor /etc/boaglio-ask/boaglio-ask.env # the Groq key: only there, never in git
deploy/deploy.sh deploy                 # build with tests, start, health check
```

Later only `git pull` and `deploy/deploy.sh deploy`. A release that doesn't answer is replaced by the previous one;
`rollback`, `status` and `logs` too. The script deletes nothing: old releases stay in `/opt/boaglio-ask/releases`.

The configuration of the web server is not here. Its proxy must remove `X-Forwarded-For` and `Forwarded` sent by the
browser and add the real address: `QuestionLimit` counts by it. Give it a timeout of 150 seconds, for the calls to Groq.

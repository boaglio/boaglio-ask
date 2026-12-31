# ask.boaglio.com – Ask my blog

A reader asks a question about [boaglio.com](https://boaglio.com), its posts, tutorials, projects, favorite tech movies and series and author, in Portuguese (`/`) or English (`/en/`). A model on Groq writes
the SQL, H2 runs it, and the model turns the rows into the answer. The page is a chat and shows only the answers;
each question is independent, the server keeps no conversation.
Java 25, Spring Boot 4.2, Spring AI 2.1, H2 in memory. Live at <https://ask.boaglio.com>.

## How it works

`PostsLoader` copies `/posts.json`, `/tutorials.json`, `/projects.json`, `/favorites.json` (series and movies) and `/about.json`
(who Fernando is) of the blog to H2, at the start and every hour. Only data that is already public. Then, for each question:

```mermaid
flowchart TD
    Q(["Question"]) --> V{"Empty, or more than<br/>200 letters?"}
    V -- "yes" --> E1["Message: write or shorten it"]
    V -- "no" --> L{"Posts loaded?"}
    L -- "no" --> E2["Message: try again in a minute"]
    L -- "yes" --> C{"Answer saved today?"}
    C -- "yes: cache hit" --> A(["Answer"])
    C -- "no: cache miss" --> P{"GroqPause: waiting<br/>after a limit of Groq?"}
    P -- "yes" --> E3["Message: the AI reached its limit"]
    P -- "no" --> K{"QuestionLimit: too many<br/>from this address or today?"}
    K -- "yes" --> E4["Message: no more questions for now"]
    K -- "no" --> G1["Groq writes the SQL<br/>from the question, the tables and the categories"]
    G1 --> I{"Can the tables<br/>answer it?"}
    I -- "no" --> E5["Message: I can't answer that"]
    I -- "yes" --> S{"SqlCheck:<br/>is the SQL allowed?"}
    S -- "yes" --> H{"H2 runs it as READER:<br/>2 seconds, 50 rows. Worked?"}
    S -- "no" --> R{"First try?"}
    H -- "no" --> R
    R -- "yes: Groq gets the error" --> G1
    R -- "no" --> E6["Message: ask in another way"]
    H -- "yes" --> G2["Groq writes the answer<br/>from the rows"]
    G2 --> M["Save the answer for today"]
    M --> A
```

If a call to Groq fails, the reader gets a message; when the reason is a limit of Groq, `GroqPause` also starts.

One question makes two calls to Groq, or three when the first SQL fails, and none on a cache hit. Saved answers are
forgotten on the next day, when the data of the blog changes and with a restart. `AskService` has these steps, `SqlWriter`
the prompts, and `BlogDatabase` the tables and the saved answers.

### What it can answer

Only what the tables have. For anything else the model says that it is not possible, and the reader gets "I can't answer that".

| Table | Questions about |
|-------|-----------------|
| `post`, `post_category` | titles, dates, categories, number of comments and length of the posts; not their text |
| `tutorial` | titles and subjects of the tutorials that are pages of the blog |
| `project` | what each project of Fernando is |
| `favorite` | tech movies and series that Fernando recommends |
| `about` | who Fernando is: studies, work, open source contributions, books and where to buy them, and social networks, from the about page and the menu of the blog |

When a good question is refused, look for its `Groq response` with `"possible":false` in the [logs](#logs): the tables don't
have the data, or the rules in `SqlWriter` don't explain where it is.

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
  "cacheHits": 2,
  "databaseRequests": 10,
  "tokens": { "total": 24200, "requests": 20, "averagePerRequest": 1210 }
}
```

- `groqStatus`: `open`, or `closed` after Groq says that a limit was reached. `groqRetryInSeconds` is the time until the app
  can call it again. Other problems of Groq, such as a wrong key, don't close it.
- `questions`: accepted questions, also the repeated ones that use a saved answer; not the ones over a limit.
- `cacheHits`: the ones of `questions` that used a saved answer, without calling Groq.
- `databaseRequests`: queries written by the model that ran in H2, also the ones that failed there.
- `tokens.requests`: calls to Groq, not questions.

Everything is counted in memory: a restart or a deploy starts it again.

## Logs

The app writes to the console, and on the server systemd keeps it in the journal:

```bash
deploy/deploy.sh logs                                     # last 100 lines and the new ones, in the git clone
journalctl -u boaglio-ask --since today                   # from any folder
journalctl -u boaglio-ask --since today | grep "Groq "    # only the calls to Groq
journalctl -u boaglio-ask --since today | grep -E "WARN|ERROR"
```

Each call to Groq has a request and a response (or an error) with the same number, which starts again with a restart:

```
Groq request #7: user: Qual o post mais longo?
Groq response #7 (612 ms, 1930 tokens, STOP): {"possible":true,"sql":"SELECT title, words FROM post ..."}
Groq request #8: user: Question: Qual o post mais longo?\n\nRows:\ntitle | words\n...
Groq response #8 (430 ms, 310 tokens, STOP): O post mais longo é ...
```

The first response of a question has the SQL, and its second request has the rows. When the first SQL fails, there is one
more call between them, with the error. A repeated question uses the saved answer: it has only `Cache hit`.

| Message | |
|---------|-|
| `posts loaded from`, `items loaded from` | the copy of the blog changed |
| `Cache hit` | the question has a saved answer: Groq is not called |
| `Cache miss` | it doesn't: the app calls Groq, if no limit was reached |
| `Query refused or wrong, trying again` | the first SQL failed |
| `No good query for` | the second one failed too |
| `Groq error` | no answer from Groq: down, wrong key or a limit |
| `Groq reached a limit, no calls for` | new questions wait, see `GroqPause` |

Settings, in `/etc/boaglio-ask/boaglio-ask.env` on the server, and then `systemctl restart boaglio-ask`:

- `LOGGING_LEVEL_COM_BOAGLIO_ASK=debug`: also the system prompt (rules, tables and categories) of each call, which is long.
- `LOGGING_LEVEL_COM_BOAGLIO_ASK_GROQ=warn`: no requests and responses, only the errors.

The log has what the readers write, but not their addresses. The logs of the tests are in `target/surefire-reports/*-output.txt`.

## Protections

The SQL comes from a model that reads what a stranger typed, so nothing in it is trusted:

- `SqlCheck` accepts one `SELECT`, functions from a list, and at most two tables. A new function goes in that list, if
  it can't use much memory or CPU.
- The query runs as an H2 user that can only read the tables with the data of the blog, for 2 seconds, with 50 rows, two at a time.
- The page shows the answer as text. An address in it is a link only if it is one that the blog sent (`AnswerLinks`).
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

Add `POSTS_URL=http://localhost:8080/posts.json` to read the posts of a local blog, and `TUTORIALS_URL`, `PROJECTS_URL`, `FAVORITES_URL` and `ABOUT_URL` for the rest. All the settings are in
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

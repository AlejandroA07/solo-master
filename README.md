# Solo Master

Solo Master is a personal mastery coach for learning software development deeply.

Instead of rewarding content consumption, it asks the learner to explain, write, diagnose, refactor, and recognize code before providing help. Weak areas return through targeted practice until the learner can demonstrate the skill without assistance.

## Current status

Open **Today** for a ten-minute English lesson about databases. Start with a warm-up, then practise for seven sessions with worked examples, feedback and typing. **Course** shows progress, independent checks and a prepared follow-up. **Go further** lets you change a query on sample data. The learning pilot works without a model key.

Open **Java** to review and approve the first activity on off-by-one errors. Explain a loop
boundary, fix the candidate from `tickets/003-loop-boundary.md` in the Job Desk checkout, and
schedule a new independent question for two days later.

Open **Skills** to see your SQL attempts, independent passes and next review dates.
Developer Labs results appear there as practice results.

**Today** puts an available due independent check first and can suggest a practice exercise
from an unresolved mistake in the last seven days.

If a skill is due and you have seen all its prepared checks, open **SQL review sets** from
**Skills**. Review the worked example and approve a set of six fresh questions for that skill.
Today offers an approved question when it is due. Each question accepts one independent answer.

## Research inbox

Set `SOLOMASTER_VAULT_PATH` to your Obsidian vault. Save articles with Obsidian Web Clipper directly under
`SoloMaster/Research/Clipped/` as Markdown notes. Set the template's `source` property to `{{url}}` and
the note body to `{{content}}`. The app also uses `title`, `author` and `published` when available.
See the [Obsidian template guide](https://obsidian.md/help/web-clipper/templates).

Open **Inbox** and select **Run now**. Solo Master sends the saved text to the configured model and
writes an unreviewed brief with a link to a source copy in the vault. The original clip stays intact.
Clips with the same source URL share one inbox item. The optional Research playlist shares the
limit of ten items per run. Failed items can retry on a later run.

You can also put one URL per line in `SoloMaster/Research/research-inbox.md`. Plain URLs,
Markdown bullets and labelled Markdown links work. **Run now** reads the file and keeps it intact.
YouTube links can use captions. Other links wait for a clip or pasted text.

If **New research** cannot write a brief, it shows whether it saved the submission for retry.
Select **Run now** to retry from the inbox. The private recovery copy stays in the vault until
a brief has been saved.

Open **Briefs** to review past research. On a brief, choose **Try**, **Keep for reference**,
or **Archive**, then save. Filter the list by decision to return to work you set aside. Decisions
live in the Obsidian brief, and **Unreviewed** puts a brief back in the review queue.

On a reviewed brief, open **Draft a practice question** and copy a claim from the body of the
brief. In **Drafts**, write a question and an example answer, then choose **Approve for practice**.
The approved exercise is available from **Drafts**, with a link back to its source.

Use **Discussion** on a brief to ask about a claim or trade-off. The configured Research model
receives the brief, recent discussion, and your question. Solo Master saves the dated reply and
its model details in the same Obsidian brief, where later questions can build on it.

Use **Verify a claim** to open the original source or its saved Obsidian copy. Copy a claim
from the brief and record the location, what the source shows and what is still uncertain.
The dated verification stays in the same Obsidian brief.

## Using the pilot

The first database week starts Monday 21 December 2026 in Stockholm. A warm-up and a follow-up are available outside the seven sessions. Use **Course** to choose any day. Each session credits study (30%), practice (40%), a check (20%) and visible typing (10%). On a new day the next unfinished core session comes first. The course percentage averages the seven sessions. Only a fresh independent answer and two later successes can demonstrate mastery.

**Notes** uses Markdown under `SoloMaster/Learning/Notes/` in the configured Obsidian vault. Set `SOLOMASTER_VAULT_PATH` or use the existing Research configuration. Keep generated filenames when editing in Obsidian. Mark suggestions with `#next-week`. A conflicting save offers to keep both versions. Copy your draft if the vault is unavailable.

**Vocabulary** accepts entries in the ignored, untracked `.scratch/language.md` file in this checkout. Git must be available. Each entry takes the form `- term | short reason | safe practice sentence`. Leave out chats, private code and sensitive information. Approve, edit or dismiss entries in batches. Only approved examples enter personal typing practice.

## Developer Labs

Open **Labs** and choose **Single alert** or **Morning report**. Select **Get practice files**, open `jobs.db` in DBeaver or Terminal, and inspect `job_runs`. Save your query in the file shown for that assignment. **Help me get started** has connection steps and copyable Terminal commands.

On macOS, select **Check solution** to compare the saved query against four fictional mornings.
Open **Inspect rows** to compare expected and returned rows for a failed scenario. From the
repository root, `node scripts/check-lab.mjs alert` and `node scripts/check-lab.mjs report` use the
same checker and saved results. Set `SOLOMASTER_PORT` when the running app uses a different port.

Open **Check history** to see completed comparisons for the selected assignment and which
used the currently saved SQL. Open **Resume lab** from **Skills** or return to **Labs** to pick
up where you left off. The upgrade keeps each checkpoint's last saved comparison, and subsequent
checks build its history.

The checker needs Python 3.11 or later with an SQLite build that supports a hard heap limit and
the native macOS sandbox. Set `SOLOMASTER_LABS_PYTHON` to an absolute Python path if the checker
doesn't find a suitable interpreter. Manual practice in DBeaver or Terminal works independently.

After investigating, use **Write a handover** to summarise the latest attempts for Support.
Write your own update before opening the example. **Save to Notes** stores your handover in
Solo Master and the configured Obsidian vault.

Use **Practise lab terms in Typing** or select **Overnight jobs handover** under **Typing → Passage**.
The passage gives you extra English practice without changing course credit or lab results.

The default lab folder is `.scratch/labs/overnight-jobs/`. Set `SOLOMASTER_LABS_PATH` to choose another parent folder. Repeating setup fills in missing files and preserves files you already have. Back up your saved SQL separately from the Solo Master application database.

## Backup and recovery

The local SQLite file contains practice history, lab check results, correction decisions and the
Research queue. Use Python 3 to copy a trusted database to a new private file. The script checks
integrity and refuses to replace an existing file. Preserve your vault and the private language log separately.

```bash
python3 scripts/snapshot.py solo-master.db /path/to/private/backup.db
python3 scripts/snapshot.py /path/to/private/backup.db /path/to/private/restored.db
SOLOMASTER_DB_PATH=/path/to/private/restored.db SOLOMASTER_PORT=8091 ./gradlew bootRun
```

Check the restored copy before using it as your active database. Keep backups private and outside the project. A synced vault can share them with your other devices.

## Working product hypothesis

> After learning one small Java topic with Solo Master, the learner can explain and solve a fresh problem several days later without AI assistance better than they could using ordinary notes or tutorials.

## Stack

- Java 21 LTS, built with Gradle (Kotlin DSL) and the committed wrapper
- Spring Boot with Spring MVC and Thymeleaf server-rendered pages
- JUnit 5 and Spring Boot Test
- Spotless with google-java-format
- SQLite, Spring JDBC and Flyway migrations
- Local-first, single-user modular monolith

## Run it

```bash
./gradlew bootRun        # http://127.0.0.1:8090 (SOLOMASTER_PORT to change)
./scripts/verify.sh      # full quality gate
```

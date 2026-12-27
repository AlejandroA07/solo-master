package dev.solomaster.research;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

/** Run now through the real running app, with the playlist, captions and model faked. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InboxPageTests {

  private static final String ARTICLE_URL = "https://example.test/article";
  private static final String ARTICLE_TEXT = "A retry can recover a failed overnight job.";
  @TempDir static Path vaultDir;
  @TempDir static Path dbDir;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("solomaster.research.vault-path", vaultDir::toString);
    registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + dbDir.resolve("inbox-test.db"));
  }

  static final String NO_CAPTIONS = "nocaptions0";

  @TestConfiguration
  static class Fakes {
    @Bean
    @Primary
    FakePlaylist fakePlaylist() {
      return new FakePlaylist();
    }

    @Bean
    @Primary
    FakeModel fakeModel() {
      return new FakeModel();
    }

    @Bean
    @Primary
    TranscriptFetcher fakeTranscriptFetcher() {
      return new TranscriptFetcher(List.of("unused"), Duration.ZERO, 0) {
        @Override
        String fetch(String videoId) {
          if (videoId.equals(NO_CAPTIONS)) {
            throw new TranscriptUnavailableException(
                TranscriptUnavailableException.Reason.NO_CAPTIONS);
          }
          return "[00:01] Captions for " + videoId;
        }
      };
    }

    @Bean
    @Primary
    YouTubeVideoDetails fakeVideoDetails() {
      return new YouTubeVideoDetails("https://unused.example", "", RestClient.create());
    }

    /** Runs synchronously, so a test sees the finished run as soon as Run now returns. */
    @Bean
    @Primary
    InboxRun synchronousInboxRun(
        FakePlaylist playlist, RunItems items, BriefService briefs, ResearchVault vault) {
      return new InboxRun(playlist, items, briefs, vault, Runnable::run, Clock.systemUTC());
    }
  }

  static class FakePlaylist extends YouTubePlaylist {
    final List<Video> videos = new ArrayList<>();
    final AtomicInteger reads = new AtomicInteger();
    volatile String setupProblem;

    FakePlaylist() {
      super("https://unused.example", "unused", "PLunused_0000", RestClient.create());
    }

    @Override
    String setupProblem() {
      return setupProblem;
    }

    @Override
    List<Video> videos() {
      reads.incrementAndGet();
      return List.copyOf(videos);
    }
  }

  static class FakeModel implements ModelClient {
    final AtomicBoolean down = new AtomicBoolean();
    final AtomicInteger calls = new AtomicInteger();
    volatile ModelPrompt lastPrompt;

    @Override
    public ModelReply complete(ModelPrompt prompt, Predicate<String> usable) {
      calls.incrementAndGet();
      lastPrompt = prompt;
      if (down.get()) {
        throw new ModelUnavailableException(
            List.of(
                "model-a: out of free quota or rate limited (HTTP 429)",
                "model-b: unreachable (network error or timeout)"));
      }
      return new ModelReply(BriefPromptTests.COMPLETE_BRIEF, "fake", "fake-model");
    }
  }

  @LocalServerPort private int port;
  @Autowired private FakePlaylist playlist;
  @Autowired private FakeModel model;
  @Autowired private JdbcClient db;

  @BeforeEach
  void reset() throws IOException {
    db.sql("DELETE FROM run_item").update();
    playlist.videos.clear();
    playlist.reads.set(0);
    playlist.setupProblem = null;
    model.down.set(false);
    model.calls.set(0);
    model.lastPrompt = null;
    Files.deleteIfExists(vaultDir.resolve("SoloMaster/Research/research-inbox.md"));
    for (String folder : List.of("Briefs", "Sources", "Clipped", "Pending")) {
      Path notes = vaultDir.resolve("SoloMaster/Research/" + folder);
      if (Files.isSymbolicLink(notes)) {
        Files.delete(notes);
      } else if (Files.isDirectory(notes)) {
        try (Stream<Path> files = Files.list(notes)) {
          for (Path note : files.toList()) {
            Files.delete(note);
          }
        }
      }
    }
  }

  @Test
  void ordersSavedInstantsWithDifferentFractionalPrecision() {
    var items = new RunItems(db);
    items.addQueued(
        InboxRun.PLAYLIST,
        "aaaaaaaaaaa",
        "Older",
        java.time.Instant.parse("2026-12-28T08:44:41.123Z"));
    items.addQueued(
        InboxRun.PLAYLIST,
        "bbbbbbbbbbb",
        "Newer",
        java.time.Instant.parse("2026-12-28T08:44:41.123456Z"));

    assertThat(items.pending(10, InboxRun.INBOX_LINK))
        .extracting(RunItems.RunItem::title)
        .containsExactly("Older", "Newer");
    assertThat(items.recent(10))
        .extracting(RunItems.RunItem::title)
        .containsExactly("Newer", "Older");
  }

  @Test
  void showsAnEmptyInbox() {
    String page = page();

    assertThat(page)
        .contains("data-testid=\"inbox-heading\"")
        .contains("data-testid=\"inbox-empty\"")
        .contains("data-testid=\"run-now\"")
        .contains("href=\"/research/inbox\"");
  }

  @Test
  void readsTheInboxFileWithoutEditingItAndPairsArticlesWithClips() throws IOException {
    playlist.setupProblem = "Playlist optional.";
    String markdown =
        """
        # Research
        - [A video](https://youtu.be/aaaaaaaaaaa)
        - https://www.youtube.com/watch?v=aaaaaaaaaaa
        - [Article to read](https://example.test/article)
        private context belongs in the vault
        ```
        https://youtu.be/bbbbbbbbbbb
        ```
        """;
    Path research = Files.createDirectories(vaultDir.resolve("SoloMaster/Research"));
    Path file = Files.writeString(research.resolve("research-inbox.md"), markdown);

    runNow(null);
    assertThat(page()).contains("A video", "Article to read", "Needs text");
    assertThat(statuses()).containsExactly(RunItems.DONE, RunItems.QUEUED);
    assertThat(model.calls.get()).isEqualTo(1);
    assertThat(model.lastPrompt.user()).doesNotContain("private context");
    assertThat(Files.readString(file)).isEqualTo(markdown);

    clip("Article.md", article(ARTICLE_URL));
    runNow(null);
    assertThat(statuses()).containsExactly(RunItems.DONE, RunItems.DONE, RunItems.DONE);
    assertThat(briefNames()).hasSize(2);
    assertThat(model.calls.get()).isEqualTo(2);
    assertThat(Files.readString(file)).isEqualTo(markdown);
  }

  @Test
  void rejectsASymlinkedInboxFile() throws IOException {
    Path outside =
        Files.writeString(dbDir.resolve("outside-inbox.md"), "https://youtu.be/aaaaaaaaaaa");
    Path research = Files.createDirectories(vaultDir.resolve("SoloMaster/Research"));
    Files.createSymbolicLink(research.resolve("research-inbox.md"), outside);

    runNow(null);

    assertThat(statuses()).isEmpty();
    assertThat(model.calls.get()).isZero();
    assertThat(page())
        .contains("Couldn&#39;t read research-inbox.md")
        .doesNotContain(outside.toString());
  }

  @Test
  void keepsAFailedFormSubmissionAndRetriesTheOriginalText() throws IOException {
    model.down.set(true);
    assertThat(submitArticle("https://elsewhere.test", "Foreign request").status()).isEqualTo(403);
    assertThat(statuses()).isEmpty();
    assertThat(submitArticle(null, ARTICLE_TEXT).status()).isEqualTo(503);
    assertThat(submitArticle(null, ARTICLE_TEXT).status()).isEqualTo(503);
    assertThat(statuses()).containsExactly(RunItems.FAILED);
    assertThat(page())
        .contains("Saved submission", "Retained article", "model-a: out of free quota")
        .doesNotContain(ARTICLE_TEXT);
    Path pending = vaultDir.resolve("SoloMaster/Research/Pending");
    try (Stream<Path> files = Files.list(pending)) {
      assertThat(files.count()).isEqualTo(1);
    }

    model.down.set(false);
    runNow(null);
    assertThat(statuses()).containsExactly(RunItems.DONE);
    assertThat(model.lastPrompt.user()).contains(ARTICLE_TEXT);
    assertThat(
            Files.readString(
                briefFor(db.sql("SELECT item_key FROM run_item").query(String.class).single())))
        .contains("submission_id:");
    try (Stream<Path> files = Files.list(pending)) {
      assertThat(files.count()).isZero();
    }
    runNow(null);
    assertThat(model.calls.get()).isEqualTo(3);
    assertThat(briefNames()).hasSize(1);
  }

  @Test
  void aSuccessfulFormRetryClearsTheQueuedRetry() {
    model.down.set(true);
    assertThat(submitArticle(null, ARTICLE_TEXT).status()).isEqualTo(503);

    model.down.set(false);
    assertThat(submitArticle(null, ARTICLE_TEXT).status()).isEqualTo(302);
    runNow(null);

    assertThat(statuses()).containsExactly(RunItems.DONE);
    assertThat(briefNames()).hasSize(1);
    assertThat(model.calls.get()).isEqualTo(2);
  }

  @Test
  void writesABriefForEveryNewPlaylistVideo() throws IOException {
    video("aaaaaaaaaaa", "Loops in Java");
    video("bbbbbbbbbbb", "Records explained");

    Result result = runNow(null);

    assertThat(result.status()).isEqualTo(303);
    assertThat(result.location()).endsWith("/research/inbox");
    assertThat(briefNames()).hasSize(2);
    assertThat(statuses()).containsOnly(RunItems.DONE);
    String brief = Files.readString(briefFor("aaaaaaaaaaa"), UTF_8);
    assertThat(brief)
        .contains("source_url: \"https://www.youtube.com/watch?v=aaaaaaaaaaa\"")
        .contains("status: unreviewed");
    assertThat(page())
        .contains("Loops in Java")
        .contains("Records explained")
        .contains("Briefed")
        .contains("href=\"/research/briefs/" + briefFor("aaaaaaaaaaa").getFileName() + "\"");
  }

  @Test
  void neverBriefsAVideoTwice() throws IOException {
    Path briefs = Files.createDirectories(vaultDir.resolve("SoloMaster/Research/Briefs"));
    Files.writeString(
        briefs.resolve("2026-11-01-already.md"),
        "---\nsource_url: \"https://youtu.be/aaaaaaaaaaa\"\n---\n",
        UTF_8);
    video("aaaaaaaaaaa", "Briefed by hand");
    video("bbbbbbbbbbb", "New one");

    runNow(null);
    runNow(null);

    assertThat(model.calls.get()).isEqualTo(1);
    assertThat(briefNames()).hasSize(2);
    assertThat(statuses()).containsOnly(RunItems.DONE);
    assertThat(page()).contains("href=\"/research/briefs/2026-11-01-already.md\"");
  }

  @Test
  void keepsTheQueueWhenNoModelCanAnswerAndRetriesOnTheNextRun() {
    video("aaaaaaaaaaa", "First");
    video("bbbbbbbbbbb", "Second");
    model.down.set(true);

    runNow(null);

    assertThat(model.calls.get()).isEqualTo(1);
    assertThat(briefNames()).isEmpty();
    assertThat(statuses()).containsExactly(RunItems.FAILED, RunItems.QUEUED);
    assertThat(page())
        .contains("data-testid=\"inbox-last-problem\"")
        .contains("midnight Pacific")
        .contains("model-a: out of free quota or rate limited (HTTP 429)")
        .contains("model-b: unreachable (network error or timeout)")
        .contains("Tried 1 time(s)");

    model.down.set(false);
    runNow(null);

    assertThat(briefNames()).hasSize(2);
    assertThat(statuses()).containsOnly(RunItems.DONE);
    assertThat(page()).doesNotContain("data-testid=\"inbox-last-problem\"");
  }

  @Test
  void recordsAVideoWithoutCaptionsAndCarriesOn() {
    video(NO_CAPTIONS, "Silent video");
    video("bbbbbbbbbbb", "Has captions");

    runNow(null);

    assertThat(statuses()).containsExactly(RunItems.FAILED, RunItems.DONE);
    assertThat(page()).contains("Couldn&#39;t get captions for this video");
  }

  @Test
  void sharesTheTenBriefLimitBetweenBothIntakeChannels() throws IOException {
    for (int i = 0; i < InboxRun.MAX_ITEMS_PER_RUN - 1; i++) {
      video(String.format("video%06d", i), "Video " + i);
    }
    for (int i = 0; i < 3; i++) {
      clip("Article " + i + ".md", article(ARTICLE_URL + i));
    }

    runNow(null);

    assertThat(briefNames()).hasSize(InboxRun.MAX_ITEMS_PER_RUN);
    assertThat(statuses()).filteredOn(RunItems.QUEUED::equals).hasSize(2);
  }

  @Test
  void briefsClippedArticlesWithoutAPlaylist() throws IOException {
    playlist.setupProblem = "No playlist is configured. Set YOUTUBE_PLAYLIST_ID.";
    String markdown =
        """
        ---
        source: "https://example.test/article"
        title: 'Retries: a <practical> guide'
        author:
          - "A. Writer"
          - "B. Writer"
        published: 2026-12-01
        unrelated: "Keep private metadata out of the prompt"
        ---

        A retry can recover a failed overnight job.
        """;
    Path original = clip("Saved article.md", markdown);

    Result result = runNow(null);

    assertThat(result.status()).isEqualTo(303);
    assertThat(playlist.reads.get()).isZero();
    assertThat(statuses()).containsExactly(RunItems.DONE);
    String name = briefFor(ARTICLE_URL).getFileName().toString();
    assertThat(Files.readString(briefFor(ARTICLE_URL)))
        .contains(
            "type: article",
            "transcript_source: obsidian-web-clipper",
            "source_url: \"https://example.test/article\"",
            "author: \"A. Writer, B. Writer\"",
            "published: \"2026-12-01\"",
            "status: unreviewed",
            "|full text]]");
    assertThat(Files.readString(vaultDir.resolve("SoloMaster/Research/Sources").resolve(name)))
        .contains(ARTICLE_TEXT, "type: article");
    assertThat(Files.readString(original)).isEqualTo(markdown);
    assertThat(model.lastPrompt.user())
        .contains("<source>\n" + ARTICLE_TEXT + "\n</source>")
        .doesNotContain("Keep private metadata out of the prompt");
    assertThat(page())
        .contains("YOUTUBE_PLAYLIST_ID")
        .contains("Retries: a &lt;practical&gt; guide", "Clipped article", "Briefed")
        .doesNotContain("data-testid=\"inbox-setup-problem\"");
  }

  @Test
  void deduplicatesClipsAndRecognizesAnExistingVaultBrief() throws IOException {
    clip("Article.md", article(ARTICLE_URL));
    clip("Article copy.md", article(ARTICLE_URL));
    clip("Already briefed.md", article("https://example.test/older"));
    Path briefs = Files.createDirectories(vaultDir.resolve("SoloMaster/Research/Briefs"));
    Files.writeString(
        briefs.resolve("2026-11-01-older.md"),
        "---\nsource_url: \"https://example.test/older\"\n---\n");

    runNow(null);
    Files.move(clippedFolder().resolve("Article.md"), clippedFolder().resolve("Renamed.md"));
    runNow(null);

    assertThat(statuses()).containsExactly(RunItems.DONE, RunItems.DONE);
    assertThat(model.calls.get()).isEqualTo(1);
    assertThat(briefNames()).hasSize(2);
    assertThat(page()).contains("href=\"/research/briefs/2026-11-01-older.md\"");
  }

  @Test
  void retriesACorrectedClipAndKeepsTheFailedClipThroughAModelOutage() throws IOException {
    Path note = clip("Article.md", "---\nsource: " + ARTICLE_URL + "\n---\n");
    runNow(null);
    assertThat(statuses()).containsExactly(RunItems.FAILED);
    assertThat(page()).contains("This clip has no article text");
    assertThat(model.calls.get()).isZero();

    Files.writeString(note, article(ARTICLE_URL));
    model.down.set(true);
    runNow(null);
    assertThat(statuses()).containsExactly(RunItems.FAILED);
    assertThat(page()).contains("No model could write the brief");

    model.down.set(false);
    runNow(null);
    assertThat(statuses()).containsExactly(RunItems.DONE);
    assertThat(model.calls.get()).isEqualTo(2);
  }

  @Test
  void skipsInvalidClipsAndDeniesLinkedFilesWithoutStoppingTheRun() throws IOException {
    Path outside =
        Files.writeString(dbDir.resolve("outside.md"), article("https://example.test/deny"));
    clip("Unsafe URL.md", article("file:///private/example.md"));
    clip("Broken properties.md", "---\nsource: [\n---\n" + ARTICLE_TEXT);
    clip(
        "Oversized.md",
        article("https://example.test/oversized") + "x".repeat(BriefService.MAX_TEXT_LENGTH));
    clip("Real article.md", article(ARTICLE_URL));
    Files.createSymbolicLink(clippedFolder().resolve("Linked.md"), outside);

    runNow(null);

    assertThat(model.calls.get()).isEqualTo(1);
    assertThat(briefNames()).hasSize(1);
    assertThat(statuses()).containsExactly(RunItems.FAILED, RunItems.DONE);
    assertThat(page())
        .contains("Skipped 3", "This clip is too long")
        .doesNotContain(outside.toString());
  }

  @Test
  void deniesAClippedFolderSymlinkAndStillBriefsVideos() throws IOException {
    Path outside = Files.createDirectories(dbDir.resolve("other-notes"));
    Files.writeString(outside.resolve("Article.md"), article(ARTICLE_URL));
    Files.deleteIfExists(clippedFolder());
    Files.createDirectories(clippedFolder().getParent());
    Files.createSymbolicLink(clippedFolder(), outside);
    video("aaaaaaaaaaa", "Video");

    runNow(null);

    assertThat(model.calls.get()).isEqualTo(1);
    assertThat(statuses()).containsExactly(RunItems.DONE);
    assertThat(page()).contains("Couldn&#39;t read Clipped").doesNotContain(outside.toString());
  }

  @Test
  void briefsClipsEvenWhenThePlaylistIsUnavailable() throws IOException {
    clip("Article.md", article(ARTICLE_URL));
    InboxRun run =
        new InboxRun(
            new FakePlaylist() {
              @Override
              List<Video> videos() {
                throw new UnavailableException("YouTube can't find the playlist (HTTP 404).");
              }
            },
            new RunItems(db),
            briefs,
            new ResearchVault(vaultDir.toString()),
            Runnable::run,
            Clock.systemUTC());

    assertThat(run.start()).isTrue();

    assertThat(run.lastProblem()).contains("HTTP 404");
    assertThat(run.isRunning()).isFalse();
    assertThat(statuses()).containsExactly(RunItems.DONE);
  }

  @Test
  void rejectsACrossSiteRunNow() throws IOException {
    video("aaaaaaaaaaa", "Not from another site");
    clip("Article.md", article(ARTICLE_URL));

    Result result = runNow("https://evil.example");

    assertThat(result.status()).isEqualTo(403);
    assertThat(playlist.reads.get()).isZero();
    assertThat(statuses()).isEmpty();
    assertThat(model.calls.get()).isZero();
  }

  @Test
  void rejectsCallerSuppliedSourcePaths() {
    int status =
        http()
            .post()
            .uri("/research/inbox/run?path=elsewhere.md")
            .exchange((request, response) -> response.getStatusCode().value());
    assertThat(status).isEqualTo(400);
    assertThat(playlist.reads.get()).isZero();
  }

  @Autowired private BriefService briefs;

  private static Path clippedFolder() {
    return vaultDir.resolve("SoloMaster/Research/Clipped");
  }

  private static Path clip(String filename, String markdown) throws IOException {
    return Files.writeString(Files.createDirectories(clippedFolder()).resolve(filename), markdown);
  }

  private static String article(String url) {
    return "---\nsource: " + url + "\n---\n\n" + ARTICLE_TEXT + "\n";
  }

  private void video(String id, String title) {
    playlist.videos.add(new YouTubePlaylist.Video(id, title));
  }

  private List<String> statuses() {
    return db.sql("SELECT status FROM run_item ORDER BY id").query(String.class).list();
  }

  private List<String> briefNames() {
    Path briefs = vaultDir.resolve("SoloMaster/Research/Briefs");
    if (!Files.isDirectory(briefs)) {
      return List.of();
    }
    try (Stream<Path> notes = Files.list(briefs)) {
      return notes.map(note -> note.getFileName().toString()).toList();
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  private Path briefFor(String videoId) {
    Optional<String> name =
        db.sql("SELECT brief_name FROM run_item WHERE item_key = ?")
            .params(videoId)
            .query(String.class)
            .optional();
    return vaultDir.resolve("SoloMaster/Research/Briefs/" + name.orElseThrow());
  }

  private record Result(int status, String location) {}

  private Result runNow(String origin) {
    return http()
        .post()
        .uri("/research/inbox/run")
        .headers(
            headers -> {
              if (origin != null) {
                headers.add("Origin", origin);
              }
            })
        .exchange(
            (request, response) ->
                new Result(
                    response.getStatusCode().value(), response.getHeaders().getFirst("Location")));
  }

  private Result submitArticle(String origin, String text) {
    var form = new LinkedMultiValueMap<String, String>();
    form.add("link", ARTICLE_URL);
    form.add("title", "Retained article");
    form.add("text", text);
    return http()
        .post()
        .uri("/research")
        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
        .headers(
            headers -> {
              if (origin != null) headers.add("Origin", origin);
            })
        .body(form)
        .exchange(
            (request, response) ->
                new Result(
                    response.getStatusCode().value(), response.getHeaders().getFirst("Location")));
  }

  private String page() {
    return http().get().uri("/research/inbox").retrieve().body(String.class);
  }

  private RestClient http() {
    return RestClient.create("http://localhost:" + port);
  }
}

package dev.solomaster.research;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ResearchPageTests {

  @TempDir static Path vaultDir;

  @DynamicPropertySource
  static void vault(DynamicPropertyRegistry registry) {
    registry.add("solomaster.research.vault-path", vaultDir::toString);
  }

  static final String DESCRIBED_VIDEO = "aaaaaaaaaaa";
  static final String UNDESCRIBED_VIDEO = "bbbbbbbbbbb";

  @TestConfiguration
  static class FakeModel {
    @Bean
    @Primary
    RecordingModelClient recordingModelClient() {
      return new RecordingModelClient();
    }

    /** Captions for any video, without running the transcript tool. */
    @Bean
    @Primary
    TranscriptFetcher fakeTranscriptFetcher() {
      return new TranscriptFetcher(java.util.List.of("unused"), java.time.Duration.ZERO, 0) {
        @Override
        String fetch(String videoId) {
          return "[00:01] Captions for " + videoId;
        }
      };
    }

    /** Details for one known video only, without touching the network. */
    @Bean
    @Primary
    YouTubeVideoDetails fakeVideoDetails() {
      return new YouTubeVideoDetails("https://unused.example", "unused", RestClient.create()) {
        @Override
        java.util.Optional<VideoDetails> lookup(String videoId) {
          return DESCRIBED_VIDEO.equals(videoId)
              ? java.util.Optional.of(
                  new VideoDetails(
                      "Records in \"Java\" 21", "Java Channel", LocalDate.of(2026, 9, 30)))
              : java.util.Optional.empty();
        }
      };
    }
  }

  /** Returns a complete brief without touching the network, and records the last prompt. */
  static class RecordingModelClient implements ModelClient {
    final AtomicReference<ModelPrompt> lastPrompt = new AtomicReference<>();

    @Override
    public ModelReply complete(ModelPrompt prompt, java.util.function.Predicate<String> usable) {
      if (prompt.user().contains("Title: model-down")) {
        throw new ModelUnavailableException(
            java.util.List.of("model-a: out of free quota or rate limited (HTTP 429)"));
      }
      lastPrompt.set(prompt);
      assertThat(usable.test(BriefPromptTests.COMPLETE_BRIEF)).isTrue();
      return new ModelReply(BriefPromptTests.COMPLETE_BRIEF, "fake", "fake-model");
    }
  }

  @LocalServerPort private int port;
  @Autowired private RecordingModelClient model;

  @Test
  void showsTheNewResearchForm() {
    var response = http().get().uri("/research/new").retrieve().toEntity(String.class);

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(response.getBody())
        .contains("data-bs-theme=\"dark\"")
        .contains("href=\"/#typing\"")
        .contains("data-testid=\"research-heading\"")
        .contains("name=\"link\"")
        .contains("name=\"text\"");
  }

  @Test
  void showsProgressWhileABriefIsBeingWritten() {
    var page = http().get().uri("/research/new").retrieve().body(String.class);

    assertThat(page)
        .contains("data-research-form")
        .contains("data-testid=\"research-progress\"")
        .contains("src=\"/js/research-progress.js\"");
    var script = http().get().uri("/js/research-progress.js").retrieve().toEntity(String.class);
    assertThat(script.getStatusCode().value()).isEqualTo(200);
    assertThat(script.getBody()).contains("[data-research-progress]");
  }

  @Test
  void turnsPastedTextIntoAnUnreviewedBriefInTheVault() throws IOException {
    Result created =
        post(
            form("https://example.com/article", "Loops and boundaries", "For loops end early."),
            null);

    assertThat(created.status()).isEqualTo(302);
    String name = LocalDate.now() + "-loops-and-boundaries.md";
    assertThat(created.location()).endsWith("/research/briefs/" + name);

    String brief = Files.readString(vaultDir.resolve("SoloMaster/Research/Briefs/" + name), UTF_8);
    assertThat(brief)
        .startsWith("---\n")
        .contains("source_url: \"https://example.com/article\"")
        .contains("type: text")
        .contains("transcript_source: pasted")
        .contains("content_hash: \"sha256:")
        .contains("provider: \"fake\"")
        .contains("model: \"fake-model\"")
        .contains("prompt_version: brief-v2")
        .contains("status: unreviewed")
        .contains(
            "# Loops and boundaries\n\nFull text: [[SoloMaster/Research/Sources/"
                + name.replace(".md", "")
                + "|full text]]\n\n## In short");
    assertThat(Files.readString(vaultDir.resolve("SoloMaster/Research/Sources/" + name), UTF_8))
        .contains("For loops end early.")
        .contains("brief: \"SoloMaster/Research/Briefs/" + name + "\"");
    assertThat(model.lastPrompt.get().user())
        .contains("# My setup")
        .contains("<source>\nFor loops end early.\n</source>");

    var page = http().get().uri("/research/briefs/" + name).retrieve().toEntity(String.class);
    assertThat(page.getBody())
        .contains("status: unreviewed")
        .contains("href=\"obsidian://open?vault=");
  }

  @Test
  void namesAVideoBriefAfterTheVideoAndRecordsChannelAndDate() throws IOException {
    Result created = post(form("https://youtu.be/" + DESCRIBED_VIDEO, "", ""), null);

    assertThat(created.status()).isEqualTo(302);
    String name = LocalDate.now() + "-records-in-java-21.md";
    assertThat(created.location()).endsWith("/research/briefs/" + name);
    String brief = Files.readString(vaultDir.resolve("SoloMaster/Research/Briefs/" + name), UTF_8);
    assertThat(brief)
        .contains("type: youtube")
        .contains("title: \"Records in \\\"Java\\\" 21\"")
        .contains("author: \"Java Channel\"")
        .contains("published: \"2026-09-30\"")
        .contains("transcript_source: youtube-transcript-api")
        .contains("# Records in \"Java\" 21\n")
        .contains("|full transcript]]");
    assertThat(Files.readString(vaultDir.resolve("SoloMaster/Research/Sources/" + name), UTF_8))
        .contains("author: \"Java Channel\"")
        .contains("published: \"2026-09-30\"")
        .contains("Captions for " + DESCRIBED_VIDEO);
    assertThat(model.lastPrompt.get().user()).contains("Title: Records in \"Java\" 21\n");
  }

  @Test
  void keepsTheVideoIdTitleWhenNoDetailsAreAvailable() throws IOException {
    Result created =
        post(form("https://www.youtube.com/watch?v=" + UNDESCRIBED_VIDEO, "", ""), null);

    String name = LocalDate.now() + "-youtube-video-" + UNDESCRIBED_VIDEO + ".md";
    assertThat(created.location()).endsWith("/research/briefs/" + name);
    assertThat(Files.readString(vaultDir.resolve("SoloMaster/Research/Briefs/" + name), UTF_8))
        .contains("author: \"\"")
        .contains("published: \"\"");
  }

  @Test
  void prefersTheTitleTypedInTheForm() {
    Result created = post(form("https://youtu.be/" + DESCRIBED_VIDEO, "My own name", ""), null);

    assertThat(created.location()).endsWith("-my-own-name.md");
  }

  @Test
  void escapesSourceControlledTextOnTheBriefPage() {
    Result created = post(form("", "<script>alert(1)</script>", "text"), null);

    var page = http().get().uri(created.location()).retrieve().toEntity(String.class);
    assertThat(page.getBody())
        .doesNotContain("<script>alert(1)</script>")
        .contains("&lt;script&gt;");
  }

  @Test
  void rejectsANonYouTubeLinkWithoutPastedText() {
    Result result = post(form("https://example.com/article", "", ""), null);

    assertThat(result.status()).isEqualTo(400);
    assertThat(result.body()).contains("Only YouTube links are fetched");
  }

  @Test
  void rejectsAnEmptySubmission() {
    Result result = post(form("", "", "   "), null);

    assertThat(result.status()).isEqualTo(400);
    assertThat(result.body()).contains("Give a YouTube link or paste the source text.");
  }

  @Test
  void rejectsOversizedText() {
    Result result = post(form("", "", "x".repeat(BriefService.MAX_TEXT_LENGTH + 1)), null);

    assertThat(result.status()).isEqualTo(400);
    assertThat(result.body()).contains("too long");
  }

  @Test
  void saysSoWhenNoModelIsAvailable() {
    Result result = post(form("", "model-down", "text"), null);

    assertThat(result.status()).isEqualTo(503);
    assertThat(result.body())
        .contains("No model could write the brief")
        .contains("Saved for retry.")
        .contains("model-a: out of free quota or rate limited (HTTP 429)");
  }

  @Test
  void rejectsACrossSitePostAndWritesNothing() throws IOException {
    Result result = post(form("", "cross-site-attempt", "text"), "https://evil.example");

    assertThat(result.status()).isEqualTo(403);
    try (Stream<Path> files = Files.walk(vaultDir)) {
      assertThat(files.map(Path::toString)).noneMatch(path -> path.contains("cross-site-attempt"));
    }
  }

  @Test
  void answersUnknownOrMalformedBriefNamesWithAnError() {
    assertThat(status("/research/briefs/2020-01-01-missing.md")).isEqualTo(404);
    assertThat(status("/research/briefs/..%2F..%2Fsecret.md")).isBetween(400, 404);
    assertThat(status("/research/briefs/notes.md")).isEqualTo(404);
  }

  @Test
  void reviewsAnExistingBriefAndFiltersByTheVaultDecision() throws IOException {
    String name = "2026-09-10-legacy-review.md";
    Path file = writeReviewBrief(name, "A \"quoted\" title", "status: unreviewed\ntriage: []");
    String original = Files.readString(file);
    assertThat(reviewPage("unreviewed")).contains(name, "A &quot;quoted&quot; title");
    assertThat(reviewPage("keep")).doesNotContain(name);

    assertThat(review(name, "keep", BriefService.sha256(original), null)).isEqualTo(303);
    String reviewed = Files.readString(file);
    assertThat(reviewed)
        .isEqualTo(
            original.replace("status: unreviewed\ntriage: []", "status: reviewed\ntriage: [keep]"));
    assertThat(reviewPage("keep")).contains(name, "Keep for reference");
    assertThat(reviewPage("unreviewed")).doesNotContain(name);

    assertThat(review(name, "unreviewed", BriefService.sha256(reviewed), null)).isEqualTo(303);
    assertThat(Files.readString(file)).isEqualTo(original);
  }

  @Test
  void rejectsForeignInvalidAndStaleReviews() throws IOException {
    String name = "2026-09-10-protected-review.md";
    Path file = writeReviewBrief(name, "Protected brief", "status: unreviewed\ntriage: []");
    String original = Files.readString(file);
    String version = BriefService.sha256(original);
    assertThat(review(name, "archive", version, "https://foreign.example")).isEqualTo(403);
    assertThat(review(name, "invented", version, null)).isEqualTo(400);
    assertThat(review(name, "archive", "invalid-version", null)).isEqualTo(400);
    assertThat(status("/research/briefs?decision=invented")).isEqualTo(400);
    assertThat(Files.readString(file)).isEqualTo(original);

    Files.writeString(file, original + "\nObsidian edit\n");
    assertThat(review(name, "archive", version, null)).isEqualTo(409);
    assertThat(Files.readString(file)).endsWith("\nObsidian edit\n");
  }

  @Test
  void preservesCustomTriageMetadataAndRejectsLinkedNotes() throws IOException {
    String name = "2026-09-10-custom-review.md";
    Path file = writeReviewBrief(name, "Custom brief", "status: reviewed\ntriage: [tool, aware]");
    String original = Files.readString(file);
    assertThat(review(name, "try", BriefService.sha256(original), null)).isEqualTo(409);
    assertThat(Files.readString(file)).isEqualTo(original);
    assertThat(reviewPage("all")).contains("Custom properties");

    String linked = "2026-09-10-linked-review.md";
    Files.createSymbolicLink(file.resolveSibling(linked), file);
    assertThat(review(linked, "archive", BriefService.sha256(original), null)).isEqualTo(404);
    assertThat(reviewPage("all")).doesNotContain(linked);
  }

  private static Path writeReviewBrief(String name, String title, String review)
      throws IOException {
    Path folder = Files.createDirectories(vaultDir.resolve("SoloMaster/Research/Briefs"));
    String safeTitle = title.replace("\"", "\\\"");
    return Files.writeString(
        folder.resolve(name),
        "---\ntitle: \""
            + safeTitle
            + "\"\n"
            + review
            + "\nother: kept\n---\n\n## In short\n\nOriginal text.\n\nstatus: unrelated body text\n");
  }

  private String reviewPage(String filter) {
    return http().get().uri("/research/briefs?decision=" + filter).retrieve().body(String.class);
  }

  private int review(String name, String decision, String version, String origin) {
    var form = new LinkedMultiValueMap<String, String>();
    form.add("decision", decision);
    form.add("version", version);
    return http()
        .post()
        .uri("/research/briefs/{name}/review", name)
        .headers(
            headers -> {
              if (origin != null) headers.add("Origin", origin);
            })
        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
        .body(form)
        .exchange((request, response) -> response.getStatusCode().value());
  }

  private record Result(int status, String location, String body) {}

  private static MultiValueMap<String, String> form(String link, String title, String text) {
    MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
    form.add("link", link);
    form.add("title", title);
    form.add("text", text);
    return form;
  }

  private Result post(MultiValueMap<String, String> form, String origin) {
    return http()
        .post()
        .uri("/research")
        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
        .headers(
            headers -> {
              if (origin != null) {
                headers.add("Origin", origin);
              }
            })
        .body(form)
        .exchange(
            (request, response) ->
                new Result(
                    response.getStatusCode().value(),
                    response.getHeaders().getFirst("Location"),
                    new String(response.getBody().readAllBytes(), UTF_8)));
  }

  private int status(String path) {
    return http()
        .get()
        .uri(URI.create("http://localhost:" + port + path))
        .exchange((request, response) -> response.getStatusCode().value());
  }

  private RestClient http() {
    return RestClient.create("http://localhost:" + port);
  }
}

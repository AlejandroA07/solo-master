package dev.solomaster.research;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BriefDiscussionTests {
  private static final String NAME = "2026-11-02-retry-notes.md";
  private static final String FIRST = "What does this imply for the morning report?";
  private static final String SECOND = "When would Support still need to act?";
  private static final String REPLY =
      "Use the latest attempt.\n## Discussion\n<script>untrusted text</script>";

  @TempDir static Path vault;
  @LocalServerPort int port;
  @Autowired FakeModel model;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("solomaster.research.vault-path", vault::toString);
    registry.add(
        "spring.datasource.url", () -> "jdbc:sqlite:" + vault.resolve("discussion-test.db"));
  }

  @TestConfiguration
  static class Fakes {
    @Bean
    @Primary
    FakeModel fakeDiscussionModel() {
      return new FakeModel();
    }
  }

  static class FakeModel implements ModelClient {
    final AtomicInteger calls = new AtomicInteger();
    final AtomicReference<ModelPrompt> prompt = new AtomicReference<>();
    volatile boolean unavailable;
    volatile Runnable duringReply = () -> {};

    @Override
    public ModelReply complete(ModelPrompt request, Predicate<String> usable) {
      calls.incrementAndGet();
      prompt.set(request);
      if (unavailable) {
        throw new ModelUnavailableException(List.of("fake: unavailable"));
      }
      duringReply.run();
      assertThat(usable.test(REPLY)).isTrue();
      return new ModelReply(REPLY, "fake", "test-model");
    }
  }

  @BeforeEach
  void resetModel() {
    model.calls.set(0);
    model.prompt.set(null);
    model.unavailable = false;
    model.duringReply = () -> {};
  }

  @Test
  void savesDatedRepliesAndContinuesFromTheRecentDiscussion() throws IOException {
    Path file = writeBrief();
    String original = Files.readString(file);
    String version = BriefService.sha256(original);

    var first = ask(version, FIRST, null);
    assertThat(first.status()).isEqualTo(303);
    assertThat(first.location()).endsWith("/research/briefs/" + NAME + "#discussion");
    assertThat(model.prompt.get().user())
        .contains("The latest retry determines current status.", FIRST)
        .doesNotContain("private_metadata");
    String saved = Files.readString(file);
    assertThat(saved)
        .startsWith(original)
        .containsPattern("(?m)^### \\d{4}-\\d{2}-\\d{2} ")
        .contains(
            "**Question**\n> " + FIRST,
            "**Answer**\n> Use the latest attempt.",
            "> ## Discussion",
            "> Research model fake / test-model");
    assertThat(getBrief())
        .contains("Discussion", FIRST, "Use the latest attempt.")
        .doesNotContain("<script>untrusted text</script>");
    assertThat(ask(version, FIRST, null).status()).isEqualTo(409);
    assertThat(model.calls.get()).isEqualTo(1);

    String after = "\n## Obsidian notes\n\nManuel's later note.\n";
    Files.writeString(file, saved + after);
    assertThat(ask(BriefService.sha256(saved + after), SECOND, null).status()).isEqualTo(303);
    assertThat(model.prompt.get().user()).contains(SECOND, FIRST, "Use the latest attempt.");
    assertThat(Files.readString(file))
        .contains("**Question**\n> " + SECOND)
        .endsWith("Manuel's later note.\n");
  }

  @Test
  void deniesForeignAndOversizedRequestsAndKeepsQuestionsDuringAnOutage() throws IOException {
    Path file = writeBrief();
    String original = Files.readString(file);
    String version = BriefService.sha256(original);
    assertThat(ask(version, FIRST, "https://foreign.example").status()).isEqualTo(403);
    assertThat(ask(version, "x".repeat(BriefDiscussion.MAX_QUESTION + 1), null).status())
        .isEqualTo(400);
    assertThat(ask(version, " ", null).status()).isEqualTo(400);
    assertThat(model.calls.get()).isZero();
    model.unavailable = true;
    var failed = ask(version, FIRST, null);
    assertThat(failed.status()).isEqualTo(503);
    assertThat(failed.body()).contains(FIRST, "No Research model could answer");
    assertThat(Files.readString(file)).isEqualTo(original);
  }

  @Test
  void preservesAnObsidianEditMadeWhileTheModelIsAnswering() throws IOException {
    Path file = writeBrief();
    String original = Files.readString(file);
    String edited = original + "\nObsidian edit during the request.\n";
    model.duringReply =
        () -> {
          try {
            Files.writeString(file, edited);
          } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
          }
        };

    var result = ask(BriefService.sha256(original), FIRST, null);

    assertThat(result.status()).isEqualTo(409);
    assertThat(result.body())
        .contains("unsaved-discussion-reply", "Use the latest attempt.", FIRST);
    assertThat(Files.readString(file)).isEqualTo(edited);
  }

  @Test
  void recordsAClaimWithSourceEvidenceAndUncertaintyWithoutUsingTheModel() throws IOException {
    Path file = writeBrief();
    String original = Files.readString(file);
    String version = BriefService.sha256(original);
    String claim = "The latest retry determines current status.";
    assertThat(getBrief())
        .contains("Open original source", "https://example.test/retry", "noopener noreferrer");

    var saved = verify(version, claim, "original", null);
    assertThat(saved.status()).isEqualTo(303);
    assertThat(saved.location()).endsWith("#verification");
    assertThat(model.calls.get()).isZero();
    String checked = Files.readString(file);
    assertThat(checked)
        .startsWith(original)
        .contains(
            "## Claim verification",
            "Partly supported",
            "> " + claim,
            "> https://example.test/retry",
            "> Report, section 2",
            "> Overnight recovery only.",
            "> Does this apply during the day?");
    assertThat(getBrief())
        .contains(
            "verification-history", "Overnight recovery only.", "Does this apply during the day?")
        .doesNotContain("<script>quoted evidence</script>");
    assertThat(verify(version, claim, "original", null).status()).isEqualTo(409);
    assertThat(Files.readString(file)).isEqualTo(checked);

    assertThat(ask(BriefService.sha256(checked), FIRST, null).status()).isEqualTo(303);
    assertThat(model.prompt.get().user())
        .contains(claim)
        .doesNotContain("Overnight recovery only.", "Does this apply during the day?");
    assertThat(getBrief()).contains("discussion-history", "verification-history");
  }

  @Test
  void refusesForeignUnknownAndUnsafeClaimsAndAllowsARealSavedCopy() throws IOException {
    Path file = writeBrief();
    String original = Files.readString(file);
    String version = BriefService.sha256(original);
    String claim = "The latest retry determines current status.";
    assertThat(verify(version, claim, "original", "https://foreign.example").status())
        .isEqualTo(403);
    assertThat(verify(version, "Invented claim", "original", null).status()).isEqualTo(400);
    assertThat(
            verify(version, "z".repeat(BriefVerification.MAX_CLAIM + 1), "original", null).status())
        .isEqualTo(400);
    assertThat(verify(version, claim, "copy", null).status()).isEqualTo(400);
    assertThat(Files.readString(file)).isEqualTo(original);

    String unsafe = original.replace("https://example.test/retry", "javascript:alert(1)");
    Files.writeString(file, unsafe);
    assertThat(getBrief()).doesNotContain("Open original source", "href=\"javascript:");
    assertThat(verify(BriefService.sha256(unsafe), claim, "original", null).status())
        .isEqualTo(400);
    Path sources = Files.createDirectories(vault.resolve("SoloMaster/Research/Sources"));
    Files.createSymbolicLink(sources.resolve(NAME), file);
    assertThat(getBrief()).doesNotContain("Open source copy in Obsidian");
    Files.delete(sources.resolve(NAME));
    Files.writeString(sources.resolve(NAME), "Original source text.");
    assertThat(getBrief()).contains("Open source copy in Obsidian");
    assertThat(verify(BriefService.sha256(unsafe), claim, "copy", null).status()).isEqualTo(303);
    assertThat(Files.readString(file)).contains("> SoloMaster/Research/Sources/" + NAME);
    Files.delete(sources.resolve(NAME));
  }

  private Result verify(String version, String claim, String source, String origin) {
    var form = new LinkedMultiValueMap<String, String>();
    form.add("version", version);
    form.add("claim", claim);
    form.add("source", source);
    form.add("location", "Report, section 2");
    form.add("finding", "partly");
    form.add("evidence", "Overnight recovery only.\n<script>quoted evidence</script>");
    form.add("uncertainty", "Does this apply during the day?");
    return submitForm("verification", form, origin);
  }

  private static Path writeBrief() throws IOException {
    Path folder = Files.createDirectories(vault.resolve("SoloMaster/Research/Briefs"));
    return Files.writeString(
        folder.resolve(NAME),
        """
        ---
        title: "Retry notes"
        private_metadata: excluded from model context
        source_url: "https://example.test/retry"
        status: reviewed
        triage: [keep]
        ---

        ## In short

        The latest retry determines current status.

        ```text
        ## Discussion
        This line belongs to the source example.
        ```
        """);
  }

  private record Result(int status, String location, String body) {}

  private Result ask(String version, String question, String origin) {
    var form = new LinkedMultiValueMap<String, String>();
    form.add("version", version);
    form.add("question", question);
    return submitForm("discussion", form, origin);
  }

  private Result submitForm(
      String action, LinkedMultiValueMap<String, String> form, String origin) {
    return client()
        .post()
        .uri("/research/briefs/{name}/{action}", NAME, action)
        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
        .headers(
            headers -> {
              if (origin != null) headers.add("Origin", origin);
            })
        .body(form)
        .exchange(
            (request, response) ->
                new Result(
                    response.getStatusCode().value(),
                    response.getHeaders().getFirst("Location"),
                    new String(
                        response.getBody().readAllBytes(),
                        java.nio.charset.StandardCharsets.UTF_8)));
  }

  private String getBrief() {
    return client().get().uri("/research/briefs/{name}", NAME).retrieve().body(String.class);
  }

  private RestClient client() {
    return RestClient.create("http://127.0.0.1:" + port);
  }
}

package dev.solomaster.research;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DraftBridgeTests {
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String CLAIM = "A retry can recover a failed job.";
  private static final String QUESTION =
      "When does Support leave a failed attempt out of the report?";
  private static final String ANSWER = "When a later attempt for the same job succeeded.";

  @TempDir static Path vault;
  @LocalServerPort int port;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("solomaster.research.vault-path", vault::toString);
    registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + vault.resolve("draft-test.db"));
  }

  @Test
  void reviewsAnExcerptAndOnlyServesAnApprovedExercise() throws IOException {
    String name = "2026-11-02-retry-review.md";
    Path brief = writeBrief(name, true);
    String original = Files.readString(brief);
    String version = BriefService.sha256(original);
    var created = propose(name, version, CLAIM, null);
    assertThat(created.status()).isEqualTo(303);
    assertThat(created.location()).endsWith("/#drafts/1");
    assertThat(propose(name, version, CLAIM, null).location()).isEqualTo(created.location());
    assertThat(Files.readString(brief)).isEqualTo(original);

    String draft = "/learning/api/drafts/1";
    assertThat(read(draft).get("excerpt").asString()).isEqualTo(CLAIM);
    assertThat(read(draft).get("sourceName").asString()).isEqualTo(name);
    assertThat(status(client().get().uri(draft + "/exercise"))).isEqualTo(404);
    assertThat(status(client().get().uri(draft + "/example"))).isEqualTo(404);
    assertThat(status(postReview(draft, "approve", 0).header("Origin", "https://foreign.example")))
        .isEqualTo(403);

    var edited = postReview(draft, "save", 0).retrieve().body(JsonNode.class);
    assertThat(edited.get("status").asString()).isEqualTo("draft");
    assertThat(edited.get("revision").asInt()).isEqualTo(1);
    assertThat(status(postReview(draft, "approve", 0))).isEqualTo(409);
    assertThat(status(client().get().uri(draft + "/exercise"))).isEqualTo(404);

    var rejected = postReview(draft, "reject", 1).retrieve().body(JsonNode.class);
    assertThat(rejected.get("status").asString()).isEqualTo("rejected");
    assertThat(status(client().get().uri(draft + "/example"))).isEqualTo(404);
    assertThat(status(postReview(draft, "approve", 2))).isEqualTo(409);
    var reopened = postReview(draft, "reopen", 2).retrieve().body(JsonNode.class);
    assertThat(reopened.get("status").asString()).isEqualTo("draft");
    assertThat(reopened.get("answer").asString()).isEqualTo(ANSWER);
    assertThat(
            postReview(draft, "approve", 3)
                .retrieve()
                .body(JsonNode.class)
                .get("status")
                .asString())
        .isEqualTo("approved");

    var exercise = read(draft + "/exercise");
    assertThat(exercise.get("question").asString()).isEqualTo(QUESTION);
    assertThat(exercise.toString()).doesNotContain(ANSWER, "\"answer\"", CLAIM);
    assertThat(read(draft + "/example").get("answer").asString()).isEqualTo(ANSWER);
    assertThat(read("/learning/api/skills").at("/skills/0/skill/successes").asInt()).isZero();
  }

  @Test
  void rejectsUnreviewedBriefsUnrelatedTextAndForeignOrigins() throws IOException {
    String unreviewed = "2026-11-01-not-reviewed.md";
    String before = Files.readString(writeBrief(unreviewed, false));
    assertThat(propose(unreviewed, BriefService.sha256(before), CLAIM, null).status())
        .isEqualTo(409);

    String reviewed = "2026-11-01-reviewed-draft.md";
    String markdown = Files.readString(writeBrief(reviewed, true));
    String version = BriefService.sha256(markdown);
    assertThat(propose(reviewed, version, "Unsourced text", null).status()).isEqualTo(400);
    assertThat(propose(reviewed, version, "status: reviewed", null).status()).isEqualTo(400);
    assertThat(propose(reviewed, version, CLAIM, "https://foreign.example").status())
        .isEqualTo(403);
    assertThat(propose(reviewed, "0".repeat(64), CLAIM, null).status()).isEqualTo(409);
  }

  private static Path writeBrief(String name, boolean reviewed) throws IOException {
    Path folder = Files.createDirectories(vault.resolve("SoloMaster/Research/Briefs"));
    String metadata =
        reviewed ? "status: reviewed\ntriage: [keep]" : "status: unreviewed\ntriage: []";
    return Files.writeString(
        folder.resolve(name),
        "---\ntitle: \"Background jobs\"\n" + metadata + "\n---\n\n## In short\n\n" + CLAIM + "\n");
  }

  private record Result(int status, String location) {}

  private Result propose(String name, String version, String excerpt, String origin) {
    var form = new LinkedMultiValueMap<String, String>();
    form.add("version", version);
    form.add("excerpt", excerpt);
    return client()
        .post()
        .uri("/research/briefs/{name}/draft", name)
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

  private RestClient.RequestBodySpec postReview(String path, String action, int revision) {
    return client()
        .post()
        .uri(path)
        .header("X-Solo-Master", "1")
        .contentType(MediaType.APPLICATION_JSON)
        .body(
            JSON.writeValueAsBytes(
                Map.of(
                    "action",
                    action,
                    "revision",
                    revision,
                    "question",
                    QUESTION,
                    "answer",
                    ANSWER)));
  }

  private JsonNode read(String path) {
    return client().get().uri(path).retrieve().body(JsonNode.class);
  }

  private int status(RestClient.RequestHeadersSpec<?> request) {
    return request.exchange((req, res) -> res.getStatusCode().value());
  }

  private RestClient client() {
    return RestClient.create("http://127.0.0.1:" + port);
  }
}

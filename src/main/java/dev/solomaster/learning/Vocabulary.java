package dev.solomaster.learning;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Import only deliberate Markdown entries. Never read a conversation or scan other projects. */
final class Vocabulary {
  record Word(String id, String term, String reason, String example) {}

  record Decision(String id, String term, String example, boolean approved) {}

  record Inbox(List<Word> pending, List<Word> approved, boolean available) {}

  private final JdbcClient db;
  private final Path log;

  Vocabulary(JdbcClient db, String location) {
    this.db = db;
    log = Path.of(location);
  }

  static Map<String, Word> entries(String content) {
    Map<String, Word> result = new LinkedHashMap<>();
    for (String line : content.lines().toList()) {
      if (!line.startsWith("- ")) continue;
      var fields = line.substring(2).split(" \\| ", -1);
      if (fields.length != 3
          || !valid(fields[0], 120)
          || !valid(fields[1], 300)
          || !valid(fields[2], 400)) continue;
      String id = fields[0].strip().toLowerCase(Locale.ROOT);
      result.putIfAbsent(id, new Word(id, fields[0], fields[1], fields[2]));
    }
    return result;
  }

  private static boolean valid(String text, int max) {
    return text != null
        && !text.isBlank()
        && text.length() <= max
        && text.chars().noneMatch(Character::isISOControl);
  }

  private boolean readable() throws IOException {
    if (!Files.isRegularFile(log, NOFOLLOW_LINKS)
        || Files.isSymbolicLink(log.toAbsolutePath().getParent())
        || Files.size(log) > 262144) return false;
    var check =
        new ProcessBuilder("git", "check-ignore", "-q", "--", log.toString())
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
    try {
      return check.waitFor(2, TimeUnit.SECONDS) && check.exitValue() == 0;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    } finally {
      check.destroy();
    }
  }

  Inbox inbox() throws IOException {
    var decided =
        db.sql("SELECT * FROM learning_word ORDER BY rowid DESC")
            .query(
                (r, i) ->
                    new Decision(
                        r.getString("id"),
                        r.getString("term"),
                        r.getString("example"),
                        r.getBoolean("approved")))
            .list();
    var approved =
        decided.stream()
            .filter(Decision::approved)
            .map(d -> new Word(d.id(), d.term(), "", d.example()))
            .toList();
    if (!readable()) return new Inbox(List.of(), approved, false);
    try (var stream = Files.newInputStream(log, NOFOLLOW_LINKS)) {
      byte[] data = stream.readNBytes(262145);
      if (data.length > 262144) throw new IOException();
      var raw = entries(new String(data, StandardCharsets.UTF_8));
      decided.forEach(d -> raw.remove(d.id()));
      return new Inbox(List.copyOf(raw.values()), approved, true);
    }
  }

  void review(List<Decision> decisions) throws IOException {
    if (decisions == null || decisions.isEmpty() || decisions.size() > 50)
      throw new IllegalArgumentException();
    var allowed = inbox().pending().stream().map(Word::id).toList();
    for (var d : decisions) {
      if (d == null
          || d.id() == null
          || !allowed.contains(d.id())
          || (d.approved() && (!valid(d.term(), 120) || !valid(d.example(), 400))))
        throw new IllegalArgumentException();
      db.sql(
              "INSERT INTO learning_word(id,term,example,approved) VALUES(?,?,?,?) ON CONFLICT(id) DO NOTHING")
          .params(
              d.id(),
              d.approved() ? d.term().strip() : "",
              d.approved() ? d.example().strip() : "",
              d.approved())
          .update();
    }
  }
}

package dev.solomaster.research;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Reads the learner's inbox and saves failed form submissions for a later manual run. */
final class ResearchIntake {
  private static final String PENDING = "Pending";
  private static final String INBOX = "research-inbox.md";
  private static final int MAX_INBOX_BYTES = 64_000;
  private static final int MAX_PENDING = 100;
  private static final int MAX_SUBMISSION_BYTES = 2_500_000;
  private static final Pattern KEY = Pattern.compile("[a-f0-9]{64}");
  private static final Pattern LINK = Pattern.compile("\\[([^\\]]{1,200})]\\((\\S+)\\)");
  private static final JsonMapper JSON = JsonMapper.builder().build();

  record Link(String url, String title) {}

  private final ResearchVault vault;

  ResearchIntake(ResearchVault vault) {
    this.vault = vault;
  }

  static String submissionKey(BriefService.Request request) {
    return BriefService.sha256(JSON.writeValueAsString(request));
  }

  List<Link> links() throws IOException {
    Path root = vault.readFolder("");
    if (root == null || Files.notExists(root.resolve(INBOX), NOFOLLOW_LINKS)) {
      return List.of();
    }
    String markdown = read(root.resolve(INBOX), MAX_INBOX_BYTES);
    List<Link> links = new ArrayList<>();
    boolean fenced = false;
    for (String line : markdown.lines().toList()) {
      String entry = line.strip();
      if (entry.startsWith("```") || entry.startsWith("~~~")) {
        fenced = !fenced;
      } else if (!fenced) {
        entry = entry.replaceFirst("^[-*+]\\s+", "");
        var link = LINK.matcher(entry);
        boolean labelled = link.matches();
        String url = labelled ? link.group(2) : entry;
        if (isWebUrl(url)) {
          String title = labelled ? link.group(1).strip() : url;
          links.add(new Link(url, title.isBlank() ? url : title));
        }
      }
    }
    return links;
  }

  synchronized String save(BriefService.Request request) throws IOException {
    String json = JSON.writeValueAsString(request);
    String key = BriefService.sha256(json);
    Path directory = vault.readFolder(PENDING);
    if (directory == null) {
      directory = vault.folder(PENDING);
    }
    Path destination = directory.resolve(key + ".json");
    if (Files.notExists(destination, NOFOLLOW_LINKS)) {
      if (savedKeys().size() >= MAX_PENDING) {
        throw new IOException("Too many pending research submissions");
      }
      Path temporary = Files.createTempFile(directory, ".submission-", ".tmp");
      try {
        Files.writeString(temporary, json, UTF_8);
        Files.createLink(destination, temporary);
      } catch (FileAlreadyExistsException e) {
        // The same submission was saved by another process.
      } finally {
        Files.deleteIfExists(temporary);
      }
    }
    if (!json.equals(read(destination, MAX_SUBMISSION_BYTES))) {
      throw new IOException("Pending submission has changed");
    }
    return key;
  }

  List<String> savedKeys() throws IOException {
    Path directory = vault.readFolder(PENDING);
    if (directory == null) {
      return List.of();
    }
    try (Stream<Path> entries = Files.list(directory)) {
      return entries
          .limit(2L * MAX_PENDING)
          .map(path -> path.getFileName().toString())
          .filter(name -> name.endsWith(".json"))
          .map(name -> name.substring(0, name.length() - 5))
          .filter(name -> KEY.matcher(name).matches())
          .sorted()
          .toList();
    }
  }

  BriefService.Request submission(String key) {
    try {
      Path path = pendingPath(key);
      if (path != null) {
        String json = read(path, MAX_SUBMISSION_BYTES);
        if (key.equals(BriefService.sha256(json))) {
          BriefService.Request request = JSON.readValue(json, BriefService.Request.class);
          if (request != null) {
            return request;
          }
        }
      }
    } catch (IOException | JacksonException e) {
      // The inbox shows a generic error without the path or the submitted text.
    }
    throw new ResearchInputException(
        "Couldn't read the saved submission. Add it again in New research.");
  }

  synchronized void remove(String key) throws IOException {
    Path path = pendingPath(key);
    if (path != null && Files.isRegularFile(path, NOFOLLOW_LINKS)) {
      Files.deleteIfExists(path);
    }
  }

  private Path pendingPath(String key) throws IOException {
    if (!KEY.matcher(key).matches()) {
      throw new IOException("Invalid submission identifier");
    }
    Path directory = vault.readFolder(PENDING);
    return directory == null ? null : directory.resolve(key + ".json");
  }

  private static String read(Path file, int maximum) throws IOException {
    if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) {
      throw new IOException("Not a regular intake file");
    }
    try (var input = Files.newInputStream(file, NOFOLLOW_LINKS)) {
      byte[] bytes = input.readNBytes(maximum + 1);
      if (bytes.length > maximum) {
        throw new IOException("Intake file is too large");
      }
      return UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }
  }

  static boolean isWebUrl(String url) {
    if (url.length() > BriefService.MAX_LINK_LENGTH) {
      return false;
    }
    try {
      URI uri = URI.create(url);
      return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
          && uri.getHost() != null
          && uri.getUserInfo() == null;
    } catch (IllegalArgumentException e) {
      return false;
    }
  }
}

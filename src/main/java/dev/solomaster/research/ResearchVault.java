package dev.solomaster.research;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLEncoder;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The Obsidian vault as seen by the research module (ADR-0004): it writes only under {@code
 * SoloMaster/Research/}. Generated notes use new filenames. Review writes check the current brief
 * version before replacing its review metadata.
 */
class ResearchVault {

  /** The research folder, relative to the vault root. */
  static final String FOLDER = "SoloMaster/Research";

  private static final Pattern NOTE_NAME =
      Pattern.compile("\\d{4}-\\d{2}-\\d{2}-[a-z0-9]+(?:-[a-z0-9]+)*\\.md");

  private static final int MAX_SLUG_LENGTH = 60;
  static final int FRONT_MATTER_BYTES = 16_384;
  private static final int MAX_BRIEF_BYTES = 256_000;
  private static final String SETUP_TEMPLATE =
      """
      # My setup

      Sent with every brief request so the **For my setup** section can judge a source
      against what I actually use. Never put passwords, API keys, or other credentials here.

      ## Tools

      ## Stack

      ## Projects

      ## Learning

      ## Goals
      """;

  private final Path vault;
  private final Path research;

  ResearchVault(String vaultPath) {
    if (vaultPath == null || vaultPath.isBlank()) {
      this.vault = null;
      this.research = null;
    } else {
      this.vault = Path.of(vaultPath).toAbsolutePath().normalize();
      this.research = vault.resolve(FOLDER);
    }
  }

  boolean isConfigured() {
    return vault != null && Files.isDirectory(vault);
  }

  /** Returns the setup note, creating an empty template first if it is missing. */
  String setupContext() {
    Path context = folder("Context");
    Path setup = contained(context, "my-setup.md");
    try {
      if (!Files.exists(setup, LinkOption.NOFOLLOW_LINKS)) {
        Files.writeString(setup, SETUP_TEMPLATE, UTF_8, StandardOpenOption.CREATE_NEW);
      }
      requireRegularFile(setup);
      return Files.readString(setup, UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * Saves the source before publishing its brief. Both notes share a name, with a suffix if either
   * path is taken. An interrupted write may leave a source copy, which a retry preserves.
   */
  String writeBrief(
      LocalDate date,
      String title,
      Function<String, String> brief,
      Function<String, String> source) {
    Path briefs = folder("Briefs");
    Path sources = folder("Sources");
    String base = date + "-" + slug(title);
    for (int suffix = 1; ; suffix++) {
      String name = (suffix == 1 ? base : base + "-" + suffix) + ".md";
      Path briefPath = contained(briefs, name);
      if (Files.exists(briefPath, LinkOption.NOFOLLOW_LINKS)) {
        continue;
      }
      try {
        Files.writeString(
            contained(sources, name), source.apply(name), UTF_8, StandardOpenOption.CREATE_NEW);
        Files.writeString(briefPath, brief.apply(name), UTF_8, StandardOpenOption.CREATE_NEW);
        return name;
      } catch (FileAlreadyExistsException e) {
        // Keep the existing note; try the next suffix.
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
  }

  Optional<String> readBrief(String name) {
    try {
      Path path = briefPath(name);
      return path == null ? Optional.empty() : Optional.of(readBrief(path));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  List<BriefReview.Summary> reviews(BriefReview.Decision decision, String before, int limit) {
    List<BriefReview.Summary> cards = new ArrayList<>();
    try {
      Path directory = readFolder("Briefs");
      if (directory == null) {
        return cards;
      }
      try (Stream<Path> files = Files.list(directory)) {
        List<String> names =
            files
                .map(file -> file.getFileName().toString())
                .filter(ResearchVault::isBriefName)
                .filter(name -> before == null || name.compareTo(before) < 0)
                .sorted(Comparator.reverseOrder())
                .toList();
        for (String name : names) {
          Path file = contained(directory, name);
          if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            continue;
          }
          try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            String header = new String(input.readNBytes(FRONT_MATTER_BYTES + 1), UTF_8);
            var card = new BriefReview(header).summary(name);
            if (decision == null || decision == card.decision()) {
              cards.add(card);
              if (cards.size() == limit) {
                break;
              }
            }
          } catch (java.nio.file.NoSuchFileException e) {
            // Obsidian can move or delete a brief while this page is loading.
          }
        }
      }
      return cards;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  enum EditResult {
    SAVED,
    MISSING,
    CHANGED
  }

  EditResult review(String name, String version, BriefReview.Decision decision) {
    return updateBrief(
        name, version, original -> new BriefReview(original).update(original, decision));
  }

  synchronized EditResult updateBrief(String name, String version, UnaryOperator<String> change) {
    try {
      Path path = briefPath(name);
      if (path == null) {
        return EditResult.MISSING;
      }
      String original = readBrief(path);
      if (!version.equals(BriefService.sha256(original))) {
        return EditResult.CHANGED;
      }
      String updated = change.apply(original);
      if (original.equals(updated)) {
        return EditResult.SAVED;
      }
      if (updated.getBytes(UTF_8).length > MAX_BRIEF_BYTES) {
        throw new ResearchInputException("This brief is too large to update.");
      }
      Path staging = Files.createTempFile(path.getParent(), ".brief-edit-", ".tmp");
      try {
        Files.writeString(staging, updated, UTF_8);
        if (briefPath(name) == null || !original.equals(readBrief(path))) {
          return EditResult.CHANGED;
        }
        Files.move(
            staging, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        return EditResult.SAVED;
      } finally {
        Files.deleteIfExists(staging);
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private Path briefPath(String name) throws IOException {
    if (!isBriefName(name)) {
      return null;
    }
    Path directory = readFolder("Briefs");
    if (directory == null) {
      return null;
    }
    Path path = contained(directory, name);
    return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) ? path : null;
  }

  private static String readBrief(Path path) throws IOException {
    try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
      byte[] bytes = input.readNBytes(MAX_BRIEF_BYTES + 1);
      if (bytes.length > MAX_BRIEF_BYTES) {
        throw new IOException("Brief is too large");
      }
      return UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
    }
  }

  record BriefIndex(Map<String, String> sources, Map<String, String> submissions) {}

  /** Existing briefs restore the queue's completion state even after a database rebuild. */
  BriefIndex briefIndex() {
    Map<String, String> sources = new LinkedHashMap<>();
    Map<String, String> submissions = new LinkedHashMap<>();
    try {
      Path briefs = readFolder("Briefs");
      if (briefs == null) {
        return new BriefIndex(sources, submissions);
      }
      try (Stream<Path> notes = Files.list(briefs)) {
        for (Path note : notes.sorted().toList()) {
          String name = note.getFileName().toString();
          if (isBriefName(name) && Files.isRegularFile(note, LinkOption.NOFOLLOW_LINKS)) {
            List<String> header = briefHeader(note);
            property(header, "source_url:").ifPresent(url -> sources.putIfAbsent(url, name));
            property(header, "submission_id:").ifPresent(id -> submissions.putIfAbsent(id, name));
          }
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return new BriefIndex(sources, submissions);
  }

  /** Finds an existing research folder without following links below the configured vault. */
  Path readFolder(String name) throws IOException {
    if (!isConfigured()) {
      return null;
    }
    Path directory = name.isEmpty() ? research : contained(research, name);
    Path current = vault;
    for (Path part : vault.relativize(directory)) {
      current = current.resolve(part);
      if (Files.notExists(current, LinkOption.NOFOLLOW_LINKS)) {
        return null;
      }
      if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
        throw new IOException("Research folder is not a regular directory");
      }
    }
    return directory;
  }

  private static List<String> briefHeader(Path note) throws IOException {
    try (var input = Files.newInputStream(note, LinkOption.NOFOLLOW_LINKS)) {
      List<String> lines = new String(input.readNBytes(FRONT_MATTER_BYTES), UTF_8).lines().toList();
      if (!lines.isEmpty() && lines.get(0).equals("---")) {
        int end = lines.subList(1, lines.size()).indexOf("---");
        if (end >= 0) {
          return lines.subList(1, end + 1);
        }
      }
      return List.of();
    }
  }

  private static Optional<String> property(List<String> header, String key) {
    for (String line : header) {
      if (line.startsWith(key)) {
        String value = line.substring(key.length()).strip();
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
          value = value.substring(1, value.length() - 1);
        }
        return value.isEmpty() ? Optional.empty() : Optional.of(value);
      }
    }
    return Optional.empty();
  }

  /** An {@code obsidian://} link that opens the brief in the Obsidian app. */
  String obsidianUri(String name) {
    requireNoteName(name);
    return noteUri("Briefs", name);
  }

  Optional<String> sourceObsidianUri(String name) {
    if (!isBriefName(name)) {
      return Optional.empty();
    }
    try {
      Path directory = readFolder("Sources");
      return directory != null
              && Files.isRegularFile(contained(directory, name), LinkOption.NOFOLLOW_LINKS)
          ? Optional.of(noteUri("Sources", name))
          : Optional.empty();
    } catch (IOException e) {
      return Optional.empty();
    }
  }

  private String noteUri(String folder, String name) {
    return "obsidian://open?vault="
        + encode(vault.getFileName().toString())
        + "&file="
        + encode(FOLDER + "/" + folder + "/" + name);
  }

  static String slug(String title) {
    String ascii =
        Normalizer.normalize(title == null ? "" : title, Normalizer.Form.NFKD)
            .replaceAll("\\p{M}", "")
            .toLowerCase(Locale.ROOT);
    String slug = trimDashes(ascii.replaceAll("[^a-z0-9]+", "-"));
    if (slug.length() > MAX_SLUG_LENGTH) {
      slug = trimDashes(slug.substring(0, MAX_SLUG_LENGTH));
    }
    return slug.isEmpty() ? "brief" : slug;
  }

  private static String trimDashes(String value) {
    int start = 0;
    int end = value.length();
    while (start < end && value.charAt(start) == '-') {
      start++;
    }
    while (end > start && value.charAt(end - 1) == '-') {
      end--;
    }
    return value.substring(start, end);
  }

  Path folder(String name) {
    if (!isConfigured()) {
      throw new IllegalStateException("Vault path is not configured");
    }
    Path folder = contained(research, name);
    try {
      Files.createDirectories(folder);
      if (!folder.toRealPath().startsWith(vault.toRealPath())) {
        throw new IllegalStateException("Research folder resolves outside the vault");
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return folder;
  }

  private Path contained(Path folder, String name) {
    Path resolved = folder.resolve(name).normalize();
    if (!resolved.startsWith(research) || !folder.equals(resolved.getParent())) {
      throw new IllegalArgumentException("Path escapes the research folder");
    }
    return resolved;
  }

  private static void requireNoteName(String name) {
    if (!isBriefName(name)) {
      throw new IllegalArgumentException("Not a research note name");
    }
  }

  static boolean isBriefName(String name) {
    return name != null && name.length() <= 128 && NOTE_NAME.matcher(name).matches();
  }

  private static void requireRegularFile(Path path) throws IOException {
    if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
      throw new IOException("Not a regular file: " + path.getFileName());
    }
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, UTF_8).replace("+", "%20");
  }
}

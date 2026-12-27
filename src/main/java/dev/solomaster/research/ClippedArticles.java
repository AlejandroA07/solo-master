package dev.solomaster.research;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;

/** Reads Web Clipper Markdown as local data and extracts the fields needed for a brief. */
final class ClippedArticles {

  static final String FOLDER = "Clipped";
  private static final int MAX_NOTES = 1_000;
  private static final int MAX_FRONT_MATTER = 16_384;
  private static final Pattern FRONT_MATTER =
      Pattern.compile("\\A\\uFEFF?---\\R(.*?)^---(?:\\R|\\z)", Pattern.MULTILINE | Pattern.DOTALL);

  record Clip(String filename, String url, String title, String author, String published) {}

  record Article(Clip clip, String text) {}

  record Scan(List<Clip> clips, int skipped) {}

  private ClippedArticles() {}

  static Scan scan(Path directory) throws IOException {
    if (directory == null) {
      return new Scan(List.of(), 0);
    }
    List<Path> notes;
    try (Stream<Path> entries = Files.list(directory)) {
      notes = entries.limit(MAX_NOTES + 1L).sorted().toList();
    }
    if (notes.size() > MAX_NOTES) {
      throw new ResearchInputException(
          "Clipped has more than 1,000 entries. Move older clips out of Clipped and try again.");
    }
    List<Clip> clips = new ArrayList<>();
    int skipped = 0;
    for (Path note : notes) {
      String name = note.getFileName().toString();
      if (name.startsWith(".") || !name.endsWith(".md")) {
        continue;
      }
      try {
        clips.add(parse(note, readPrefix(note, MAX_FRONT_MATTER + 1)).clip());
      } catch (IOException | ResearchInputException e) {
        skipped++;
      }
    }
    return new Scan(clips, skipped);
  }

  static Article read(Path directory, Clip expected) {
    if (directory == null) {
      throw unavailable();
    }
    Path note = directory.resolve(expected.filename());
    int maxLength = MAX_FRONT_MATTER + BriefService.MAX_TEXT_LENGTH;
    try {
      String markdown = readPrefix(note, maxLength + 1);
      if (markdown.length() > maxLength) {
        throw tooLong();
      }
      Article article = parse(note, markdown);
      if (!expected.url().equals(article.clip().url())) {
        throw unavailable();
      }
      if (article.text().isBlank()) {
        throw new ResearchInputException("This clip has no article text. Save the article again.");
      }
      if (article.text().length() > BriefService.MAX_TEXT_LENGTH) {
        throw tooLong();
      }
      return article;
    } catch (IOException e) {
      throw unavailable();
    }
  }

  private static String readPrefix(Path path, int limit) throws IOException {
    if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) {
      throw new IOException();
    }
    try (var reader =
        new InputStreamReader(Files.newInputStream(path, NOFOLLOW_LINKS), UTF_8.newDecoder())) {
      char[] chars = new char[limit];
      int used = 0;
      while (used < limit) {
        int read = reader.read(chars, used, limit - used);
        if (read < 0) {
          break;
        }
        used += read;
      }
      return new String(chars, 0, used);
    }
  }

  private static Article parse(Path note, String markdown) {
    Matcher header = FRONT_MATTER.matcher(markdown);
    header.region(0, Math.min(markdown.length(), MAX_FRONT_MATTER));
    header.useAnchoringBounds(false);
    if (!header.find()) {
      throw new ResearchInputException("This clip needs a Web Clipper properties block.");
    }
    Map<String, Node> properties = properties(header.group(1));
    String url = scalar(properties.get("source")).strip();
    if (!isArticleUrl(url)) {
      throw new ResearchInputException("This clip needs a web article URL in its source property.");
    }
    String filename = note.getFileName().toString();
    String title = oneLine(scalar(properties.get("title")));
    if (title.isBlank()) {
      title = oneLine(filename.substring(0, filename.length() - ".md".length()));
    }
    return new Article(
        new Clip(
            filename,
            url,
            title.isBlank() ? "Clipped article" : title,
            oneLine(authors(properties.get("author"))),
            oneLine(scalar(properties.get("published")))),
        markdown.substring(header.end()).strip());
  }

  private static Map<String, Node> properties(String yaml) {
    LoaderOptions options = new LoaderOptions();
    options.setCodePointLimit(MAX_FRONT_MATTER);
    options.setNestingDepthLimit(10);
    options.setMaxAliasesForCollections(0);
    try {
      if (new Yaml(options).compose(new StringReader(yaml)) instanceof MappingNode mapping) {
        Map<String, Node> values = new HashMap<>();
        for (NodeTuple entry : mapping.getValue()) {
          if (entry.getKeyNode() instanceof ScalarNode key
              && values.putIfAbsent(key.getValue(), entry.getValueNode()) != null) {
            throw new ResearchInputException("This clip has duplicate properties.");
          }
        }
        return values;
      }
    } catch (YAMLException e) {
      // YAML errors may quote the input. Keep those details out of the inbox and logs.
    }
    throw new ResearchInputException("This clip has unreadable Web Clipper properties.");
  }

  private static String scalar(Node node) {
    return node instanceof ScalarNode value && !Tag.NULL.equals(value.getTag())
        ? value.getValue()
        : "";
  }

  private static String authors(Node node) {
    if (node instanceof SequenceNode sequence) {
      return String.join(
          ", ",
          sequence.getValue().stream()
              .map(ClippedArticles::scalar)
              .filter(value -> !value.isBlank())
              .toList());
    }
    return scalar(node);
  }

  private static boolean isArticleUrl(String url) {
    if (url.length() > BriefService.MAX_LINK_LENGTH) {
      return false;
    }
    try {
      URI uri = URI.create(url);
      return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
          && uri.getHost() != null
          && uri.getUserInfo() == null
          && YouTubeLinks.videoId(url).isEmpty();
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private static String oneLine(String value) {
    String line = value.replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]+", " ").strip();
    int end = Math.min(line.length(), BriefService.MAX_TITLE_LENGTH);
    if (end > 0 && Character.isHighSurrogate(line.charAt(end - 1))) {
      end--;
    }
    return line.substring(0, end);
  }

  private static ResearchInputException unavailable() {
    return new ResearchInputException(
        "This clip is missing or changed. Save it back to Clipped with the same source URL, then run again.");
  }

  private static ResearchInputException tooLong() {
    return new ResearchInputException(
        "This clip is too long. Keep the article text under 400,000 characters.");
  }
}

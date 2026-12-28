package dev.solomaster.research;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/** Reads the review metadata and edits only the two properties owned by a review. */
final class BriefReview {
  private static final Pattern HEADER =
      Pattern.compile("\\A---\\r?\\n(.*?)^---(?:\\r?\\n|\\z)", Pattern.MULTILINE | Pattern.DOTALL);
  private static final Pattern STATUS = property("status");
  private static final Pattern TRIAGE = property("triage");
  private static final Pattern TITLE = property("title");
  private static final Pattern SOURCE_URL = property("source_url");

  enum Decision {
    UNREVIEWED("Unreviewed"),
    TRY("Try"),
    KEEP("Keep for reference"),
    ARCHIVE("Archive");

    private final String label;

    Decision(String label) {
      this.label = label;
    }

    public String label() {
      return label;
    }

    public String key() {
      return name().toLowerCase(Locale.ROOT);
    }

    static Optional<Decision> fromKey(String key) {
      return Arrays.stream(values()).filter(decision -> decision.key().equals(key)).findFirst();
    }
  }

  record Summary(String name, String title, Decision decision, boolean editable) {}

  private final String header;
  private final int bodyStart;
  private final MatchResult status;
  private final MatchResult triage;
  private final Decision decision;
  private final String title;

  BriefReview(String markdown) {
    var match = HEADER.matcher(markdown);
    match.region(0, Math.min(markdown.length(), ResearchVault.FRONT_MATTER_BYTES));
    match.useAnchoringBounds(false);
    boolean found = match.find();
    header = found ? match.group(1) : "";
    bodyStart = found ? match.end() : markdown.length();
    status = singleProperty(header, STATUS);
    triage = singleProperty(header, TRIAGE);
    var titleProperty = singleProperty(header, TITLE);
    title = titleProperty == null ? "" : title(titleProperty.group(1).strip());
    decision = readDecision();
  }

  Summary summary(String name) {
    return new Summary(name, title.isBlank() ? name : title, decision, decision != null);
  }

  String sourceUrl() {
    var source = singleProperty(header, SOURCE_URL);
    if (source == null) return null;
    String url = title(source.group(1).strip());
    return ResearchIntake.isWebUrl(url) ? url : null;
  }

  boolean containsExcerpt(String markdown, String excerpt) {
    return markdown.substring(bodyStart).replace("\r\n", "\n").contains(excerpt);
  }

  String update(String original, Decision selected) {
    if (decision == null) {
      throw new ResearchInputException("This brief needs standard review properties in Obsidian.");
    }
    if (decision == selected) {
      return original;
    }
    String newStatus = selected == Decision.UNREVIEWED ? "unreviewed" : "reviewed";
    String newTriage = selected == Decision.UNREVIEWED ? "[]" : "[" + selected.key() + "]";
    // Replace from right to left so the earlier property's offsets still refer to the original.
    StringBuilder updated = new StringBuilder(header);
    if (status.start() < triage.start()) {
      updated.replace(triage.start(1), triage.end(1), newTriage);
      updated.replace(status.start(1), status.end(1), newStatus);
    } else {
      updated.replace(status.start(1), status.end(1), newStatus);
      updated.replace(triage.start(1), triage.end(1), newTriage);
    }
    int start = original.indexOf('\n') + 1;
    return original.substring(0, start) + updated + original.substring(start + header.length());
  }

  private Decision readDecision() {
    if (status == null || triage == null) {
      return null;
    }
    String current = status.group(1).strip();
    String choice = triage.group(1).strip();
    if (current.equals("unreviewed") && choice.equals("[]")) {
      return Decision.UNREVIEWED;
    }
    if (current.equals("reviewed") && choice.startsWith("[") && choice.endsWith("]")) {
      return Decision.fromKey(choice.substring(1, choice.length() - 1).strip())
          .filter(value -> value != Decision.UNREVIEWED)
          .orElse(null);
    }
    return null;
  }

  private static Pattern property(String name) {
    return Pattern.compile("^" + name + ":[ \\t]*([^\\r\\n]*)", Pattern.MULTILINE);
  }

  private static MatchResult singleProperty(String header, Pattern property) {
    var match = property.matcher(header);
    if (!match.find()) {
      return null;
    }
    var result = match.toMatchResult();
    return match.find() ? null : result;
  }

  private static String title(String value) {
    if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
      return value.substring(1, value.length() - 1).replaceAll("\\\\([\\\\\"])", "$1");
    }
    return value;
  }
}

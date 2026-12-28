package dev.solomaster.research;

import java.time.LocalDate;
import java.util.Arrays;

final class BriefVerification {
  private static final String HEADING = "## Claim verification";
  static final int MAX_CLAIM = 1000;
  static final int MAX_LOCATION = 240;
  static final int MAX_NOTES = 1500;

  private BriefVerification() {}

  enum Finding {
    SUPPORTED("supported", "Supported"),
    PARTLY("partly", "Partly supported"),
    CONTRADICTED("contradicted", "Contradicted"),
    UNCLEAR("unclear", "Unclear from the source");

    final String key;
    final String label;

    Finding(String key, String label) {
      this.key = key;
      this.label = label;
    }

    public String key() {
      return key;
    }

    public String label() {
      return label;
    }
  }

  record View(String brief, String verification) {}

  record Entry(
      String claim,
      String source,
      String location,
      String finding,
      String evidence,
      String uncertainty) {
    boolean valid() {
      return text(claim, MAX_CLAIM)
          && ("original".equals(source) || "copy".equals(source))
          && text(location, MAX_LOCATION)
          && result() != null
          && text(evidence, MAX_NOTES)
          && text(uncertainty, MAX_NOTES);
    }

    private Finding result() {
      return Arrays.stream(Finding.values())
          .filter(candidate -> candidate.key.equals(finding))
          .findFirst()
          .orElse(null);
    }

    private static boolean text(String value, int limit) {
      return value != null && !value.isBlank() && value.length() <= limit && value.indexOf(0) < 0;
    }

    String selectedClaim() {
      return claim.replace("\r\n", "\n").strip();
    }
  }

  static View view(String markdown) {
    var section = BriefSection.find(markdown, HEADING);
    return section == null
        ? new View(markdown, "")
        : new View(
            section.without(markdown),
            markdown.substring(section.content(), section.end()).strip());
  }

  static String append(String markdown, LocalDate date, Entry check, String source) {
    String line = markdown.contains("\r\n") ? "\r\n" : "\n";
    String entry =
        String.join(
            line,
            "",
            "### " + date + " · " + check.result().label(),
            "",
            "**Claim from the brief**",
            BriefSection.quote(check.selectedClaim(), line),
            "",
            "**Source reviewed**",
            BriefSection.quote(source, line),
            "",
            "**Location in source**",
            BriefSection.quote(check.location().strip(), line),
            "",
            "**Evidence**",
            BriefSection.quote(check.evidence().strip(), line),
            "",
            "**Uncertainty**",
            BriefSection.quote(check.uncertainty().strip(), line),
            "",
            "");
    return BriefSection.append(markdown, HEADING, entry, line);
  }
}

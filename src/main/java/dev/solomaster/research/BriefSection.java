package dev.solomaster.research;

import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Locates app-owned Markdown sections outside front matter and fenced code. */
record BriefSection(int start, int content, int end) {
  private static final Pattern FRONT_MATTER =
      Pattern.compile("\\A---\\r?\\n.*?\\r?\\n---(?:\\r?\\n|\\z)", Pattern.DOTALL);
  private static final Pattern HEADINGS_AND_FENCES =
      Pattern.compile(
          "^((?:#{1,2} |[ \\t]{0,3}(?:`{3,}|~{3,}))[^\\r\\n]*)(?:\\r?\\n|\\z)", Pattern.MULTILINE);

  static String body(String markdown) {
    return FRONT_MATTER.matcher(markdown).replaceFirst("").strip();
  }

  static String append(String markdown, String heading, String entry, String separator) {
    var section = find(markdown, heading);
    if (section == null) {
      return markdown
          + (markdown.endsWith(separator) ? separator : separator + separator)
          + heading
          + separator
          + entry;
    }
    return markdown.substring(0, section.end()) + entry + markdown.substring(section.end());
  }

  String without(String markdown) {
    return markdown.substring(0, start) + markdown.substring(end);
  }

  static String quote(String text, String separator) {
    return text.lines()
        .map(
            line ->
                line.isBlank()
                    ? ">"
                    : "> "
                        + line.stripTrailing()
                            .replace("\\", "\\\\")
                            .replace("[", "\\[")
                            .replace("`", "\\`")
                            .replace("<", "\\<"))
        .collect(Collectors.joining(separator));
  }

  static BriefSection find(String markdown, String heading) {
    var lines = HEADINGS_AND_FENCES.matcher(markdown);
    var front = FRONT_MATTER.matcher(markdown);
    if (front.find()) {
      lines.region(front.end(), markdown.length());
    }
    int start = -1;
    int content = -1;
    String fence = "";
    while (lines.find()) {
      String line = lines.group(1).strip();
      if (line.startsWith("```") || line.startsWith("~~~")) {
        if (fence.isEmpty()) {
          int end = 0;
          while (end < line.length() && line.charAt(end) == line.charAt(0)) {
            end++;
          }
          fence = line.substring(0, end);
        } else if (line.startsWith(fence) && line.chars().allMatch(ch -> ch == line.charAt(0))) {
          fence = "";
        }
      } else if (fence.isEmpty()) {
        if (start >= 0) {
          return new BriefSection(start, content, lines.start());
        }
        if (line.equals(heading)) {
          start = lines.start();
          content = lines.end();
        }
      }
    }
    return start < 0 ? null : new BriefSection(start, content, markdown.length());
  }
}

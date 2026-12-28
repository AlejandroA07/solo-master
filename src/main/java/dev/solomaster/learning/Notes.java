package dev.solomaster.learning;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.TRUNCATE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/** Only app-created filenames in the dedicated Learning folder are editable. */
final class Notes {
  private static final Pattern NAME = Pattern.compile("lesson-[0-8]-[a-f0-9-]{36}\\.md");
  private final Path vault;

  Notes(String root) {
    vault = root.isBlank() ? null : Path.of(root).toAbsolutePath().normalize();
  }

  record Note(String id, int lesson, String text, Instant modified) {}

  record Edit(String id, Integer lesson, String original, String text) {}

  record Result(boolean conflict, Note note) {}

  private Path folder(boolean create) throws IOException {
    if (vault == null || !Files.isDirectory(vault)) throw new IOException();
    var folder = vault.toRealPath();
    for (String name : List.of("SoloMaster", "Learning", "Notes")) {
      folder = folder.resolve(name);
      if (Files.notExists(folder, NOFOLLOW_LINKS)) {
        if (!create) return null;
        Files.createDirectory(folder);
      }
      if (!Files.isDirectory(folder, NOFOLLOW_LINKS)) throw new IOException();
    }
    return folder;
  }

  private Note read(Path file) throws IOException {
    if (!Files.isRegularFile(file, NOFOLLOW_LINKS) || Files.size(file) > 16000)
      throw new IOException();
    var id = file.getFileName().toString();
    try (var stream = Files.newInputStream(file, NOFOLLOW_LINKS)) {
      byte[] data = stream.readNBytes(16001);
      if (data.length > 16000) throw new IOException();
      return new Note(
          id,
          id.charAt(7) - '0',
          new String(data, StandardCharsets.UTF_8),
          Files.getLastModifiedTime(file, NOFOLLOW_LINKS).toInstant());
    }
  }

  synchronized List<Note> list() throws IOException {
    var dir = folder(false);
    if (dir == null) return List.of();
    var result = new ArrayList<Note>();
    try (var files = Files.list(dir)) {
      for (var file :
          files.filter(p -> NAME.matcher(p.getFileName().toString()).matches()).toList()) {
        if (Files.isRegularFile(file, NOFOLLOW_LINKS) && Files.size(file) <= 16000)
          result.add(read(file));
      }
    }
    result.sort(Comparator.comparing(Note::modified).reversed());
    return result;
  }

  synchronized Result save(Edit edit) throws IOException {
    String value = edit.text();
    if (value == null
        || value.isBlank()
        || value.indexOf(0) >= 0
        || value.getBytes(StandardCharsets.UTF_8).length > 16000)
      throw new IllegalArgumentException();
    String id = edit.id();
    if (id == null) {
      var path = folder(true).resolve("lesson-" + edit.lesson() + "-" + UUID.randomUUID() + ".md");
      Files.writeString(path, value, CREATE_NEW, WRITE);
      return new Result(false, read(path));
    }
    if (!NAME.matcher(id).matches() || id.charAt(7) - '0' != edit.lesson())
      throw new IllegalArgumentException();
    var dir = folder(false);
    if (dir == null) throw new IOException();
    var path = dir.resolve(id);
    var temp = Files.createTempFile(dir, ".draft-", ".tmp");
    try {
      Files.writeString(temp, value, WRITE, TRUNCATE_EXISTING, NOFOLLOW_LINKS);
      var current = read(path);
      if (!current.text().equals(edit.original())) return new Result(true, current);
      Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      return new Result(false, read(path));
    } finally {
      Files.deleteIfExists(temp);
    }
  }
}

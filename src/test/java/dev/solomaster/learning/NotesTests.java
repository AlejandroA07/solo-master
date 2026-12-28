package dev.solomaster.learning;

import static org.assertj.core.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NotesTests {
  @TempDir Path vault;

  @Test
  void oneFileAndConcurrentChanges() throws Exception {
    var notes = new Notes(vault.toString());
    assertThat(notes.list()).isEmpty();
    var created = notes.save(new Notes.Edit(null, 1, null, "First", null));
    var id = created.note().id();
    Path file = vault.resolve("SoloMaster/Learning/Notes").resolve(id);
    assertThat(Files.readString(file)).isEqualTo("First");
    Files.writeString(file, "External");
    assertThat(notes.save(new Notes.Edit(id, 1, "First", "Draft", null)).conflict()).isTrue();
    assertThat(Files.readString(file)).isEqualTo("External");
    assertThat(notes.save(new Notes.Edit(id, 1, "External", "Combined", null)).conflict())
        .isFalse();
    assertThat(notes.list()).extracting(Notes.Note::text).containsExactly("Combined");
  }

  @Test
  void noEscapeByNameOrSymlink() throws IOException {
    var notes = new Notes(vault.toString());
    assertThatThrownBy(() -> notes.save(new Notes.Edit("../x", 1, null, "bad", null)))
        .isInstanceOf(IllegalArgumentException.class);
    Path other = Files.createDirectory(vault.resolve("other"));
    Files.createSymbolicLink(vault.resolve("SoloMaster"), other);
    assertThatThrownBy(() -> notes.save(new Notes.Edit(null, 1, null, "bad", null)))
        .isInstanceOf(IOException.class);
    assertThat(other).isEmptyDirectory();
    assertThatThrownBy(() -> new Notes("").list()).isInstanceOf(IOException.class);
  }

  @Test
  void vocabularyParsesOnlyExplicitEntries() {
    var words =
        Vocabulary.entries(
            """
        unrelated prose
        - query | A request | The query works.
        - QUERY | repeated | Duplicate
        - incomplete
        - bad | text | has | too many fields
        """);
    assertThat(words).containsOnlyKeys("query");
    assertThat(words.get("query").example()).isEqualTo("The query works.");
  }
}

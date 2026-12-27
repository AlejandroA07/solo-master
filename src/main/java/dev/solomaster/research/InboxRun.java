package dev.solomaster.research;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Run now queues videos and clips that have no brief yet. One background run at a time writes at
 * most {@link #MAX_ITEMS_PER_RUN} briefs. Failed items wait for a later manual run.
 */
class InboxRun {

  static final String PLAYLIST = "playlist";
  static final String CLIPPER = "clipper";
  static final int MAX_ITEMS_PER_RUN = 10;

  private static final Logger log = LoggerFactory.getLogger(InboxRun.class);

  private final YouTubePlaylist playlist;
  private final RunItems items;
  private final BriefService briefs;
  private final ResearchVault vault;
  private final Executor executor;
  private final Clock clock;
  private final AtomicBoolean running = new AtomicBoolean();
  private volatile String lastProblem;

  InboxRun(
      YouTubePlaylist playlist,
      RunItems items,
      BriefService briefs,
      ResearchVault vault,
      Executor executor,
      Clock clock) {
    this.playlist = playlist;
    this.items = items;
    this.briefs = briefs;
    this.vault = vault;
    this.executor = executor;
    this.clock = clock;
  }

  /** Null when Run now can start, otherwise what to set up, safe to show on the page. */
  String setupProblem() {
    if (!vault.isConfigured()) {
      return "The vault path is not configured. Set SOLOMASTER_VAULT_PATH to your Obsidian vault.";
    }
    return null;
  }

  String playlistProblem() {
    return playlist.setupProblem();
  }

  boolean isRunning() {
    return running.get();
  }

  /** Why the last run stopped early, if it did; safe to show on the page. */
  String lastProblem() {
    return lastProblem;
  }

  /** Starts a run unless one is already going or setup is missing; returns whether it started. */
  boolean start() {
    if (setupProblem() != null || !running.compareAndSet(false, true)) {
      return false;
    }
    lastProblem = null;
    try {
      executor.execute(this::runAndRelease);
    } catch (RuntimeException e) {
      running.set(false);
      throw e;
    }
    return true;
  }

  private void runAndRelease() {
    try {
      run();
    } catch (RuntimeException e) {
      log.error("Run now stopped unexpectedly", e);
      noteProblem("The run stopped unexpectedly. The app log has the details.");
    } finally {
      running.set(false);
    }
  }

  private void run() {
    Map<String, String> briefed = vault.briefedSources();
    if (playlistProblem() == null) {
      try {
        queueNewVideos(briefed);
      } catch (YouTubePlaylist.UnavailableException e) {
        noteProblem(e.getMessage());
      }
    }
    Map<String, ClippedArticles.Clip> clips = queueNewClips(briefed);
    for (RunItems.RunItem item : items.pending(MAX_ITEMS_PER_RUN)) {
      if (!process(item, clips.get(item.itemKey()))) {
        return;
      }
    }
  }

  private void queueNewVideos(Map<String, String> briefed) {
    Map<String, String> byVideo = new HashMap<>();
    briefed.forEach(
        (url, name) -> YouTubeLinks.videoId(url).ifPresent(id -> byVideo.putIfAbsent(id, name)));
    for (YouTubePlaylist.Video video : playlist.videos()) {
      queue(PLAYLIST, video.videoId(), video.title(), byVideo.get(video.videoId()));
    }
  }

  private Map<String, ClippedArticles.Clip> queueNewClips(Map<String, String> briefed) {
    Map<String, ClippedArticles.Clip> clips = new LinkedHashMap<>();
    try {
      ClippedArticles.Scan scan = ClippedArticles.scan(vault.readFolder(ClippedArticles.FOLDER));
      for (ClippedArticles.Clip clip : scan.clips()) {
        if (clips.putIfAbsent(clip.url(), clip) == null) {
          queue(CLIPPER, clip.url(), clip.title(), briefed.get(clip.url()));
        }
      }
      if (scan.skipped() > 0) {
        noteProblem(
            "Skipped "
                + scan.skipped()
                + " unreadable or invalid clip(s). Save articles as Markdown with a source URL in Clipped.");
      }
    } catch (IOException | UncheckedIOException e) {
      noteProblem("Couldn't read Clipped. Check that it is a regular folder inside the vault.");
    } catch (ResearchInputException e) {
      noteProblem(e.getMessage());
    }
    return clips;
  }

  private void queue(String channel, String key, String title, String briefName) {
    if (briefName == null) {
      items.addQueued(channel, key, title, clock.instant());
    } else {
      items.addDone(channel, key, title, briefName, clock.instant());
    }
  }

  /** Writes one brief; returns false when the run should stop because no model can answer. */
  private boolean process(RunItems.RunItem item, ClippedArticles.Clip clip) {
    try {
      String name =
          switch (item.channel()) {
            case PLAYLIST -> {
              String videoId = YouTubeLinks.requireVideoId(item.itemKey());
              yield briefs.create(
                  new BriefService.Request("https://www.youtube.com/watch?v=" + videoId, "", ""));
            }
            case CLIPPER -> briefs.createArticle(readClip(clip));
            default -> throw new IllegalStateException("Unknown research intake channel");
          };
      items.markDone(item.id(), name, clock.instant());
      return true;
    } catch (TranscriptUnavailableException e) {
      log.info("Run now: transcript unavailable for {}: {}", item.itemKey(), e.reason());
      items.markFailed(
          item.id(),
          "Couldn't get captions for this video. Paste its transcript in New research instead.",
          clock.instant());
      return true;
    } catch (ModelUnavailableException e) {
      items.markFailed(
          item.id(),
          "No model could write the brief:\n" + String.join("\n", e.failures()),
          clock.instant());
      noteProblem(
          "No model could write a brief, so the run stopped. The rest stay queued for the next"
              + " Run now. Gemini's free quota resets at midnight Pacific time.");
      return false;
    } catch (ResearchInputException e) {
      items.markFailed(item.id(), e.getMessage(), clock.instant());
      return true;
    } catch (RuntimeException e) {
      log.error("Run now: brief for item {} failed", item.id(), e);
      items.markFailed(
          item.id(), "Unexpected error. The app log has the details.", clock.instant());
      noteProblem("The run stopped on an unexpected error. The app log has the details.");
      return false;
    }
  }

  private ClippedArticles.Article readClip(ClippedArticles.Clip clip) {
    if (clip == null) {
      throw new ResearchInputException(
          "Couldn't find this clip. Save it back to Clipped with the same source URL, then run again.");
    }
    try {
      return ClippedArticles.read(vault.readFolder(ClippedArticles.FOLDER), clip);
    } catch (IOException e) {
      throw new ResearchInputException("Couldn't read Clipped. Check the folder and run again.");
    }
  }

  private void noteProblem(String message) {
    lastProblem = lastProblem == null ? message : lastProblem + " " + message;
  }
}

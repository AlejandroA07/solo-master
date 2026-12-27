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
  static final String INBOX_LINK = "inbox-link";
  static final String SUBMISSION = "submission";
  static final int MAX_ITEMS_PER_RUN = 10;

  private static final Logger log = LoggerFactory.getLogger(InboxRun.class);

  private final YouTubePlaylist playlist;
  private final RunItems items;
  private final BriefService briefs;
  private final ResearchVault vault;
  private final ResearchIntake intake;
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
    this.intake = new ResearchIntake(vault);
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
    ResearchVault.BriefIndex index = vault.briefIndex();
    Map<String, String> briefed = index.sources();
    Map<String, String> byVideo = new HashMap<>();
    briefed.forEach(
        (url, name) -> YouTubeLinks.videoId(url).ifPresent(id -> byVideo.putIfAbsent(id, name)));
    if (playlistProblem() == null) {
      try {
        for (YouTubePlaylist.Video video : playlist.videos()) {
          queue(PLAYLIST, video.videoId(), video.title(), byVideo.get(video.videoId()));
        }
      } catch (YouTubePlaylist.UnavailableException e) {
        noteProblem(e.getMessage());
      }
    }
    Map<String, ClippedArticles.Clip> clips = queueNewClips(briefed);
    queueInboxLinks(briefed, byVideo, clips);
    queueSavedSubmissions(index.submissions());
    for (RunItems.RunItem item : items.pending(MAX_ITEMS_PER_RUN, INBOX_LINK)) {
      if (!process(item, clips.get(item.itemKey()))) {
        return;
      }
    }
  }

  private void queueInboxLinks(
      Map<String, String> briefed,
      Map<String, String> byVideo,
      Map<String, ClippedArticles.Clip> clips) {
    try {
      for (ResearchIntake.Link link : intake.links()) {
        var videoId = YouTubeLinks.videoId(link.url());
        if (videoId.isPresent()) {
          String id = videoId.get();
          queue(PLAYLIST, id, link.title(), byVideo.get(id));
        } else if (!clips.containsKey(link.url()) || briefed.containsKey(link.url())) {
          queue(INBOX_LINK, link.url(), link.title(), briefed.get(link.url()));
        }
      }
    } catch (IOException e) {
      noteProblem(
          "Couldn't read research-inbox.md. Use a regular UTF-8 Markdown file up to 64 KB.");
    }
  }

  private void queueSavedSubmissions(Map<String, String> briefed) {
    try {
      for (String key : intake.savedKeys()) {
        String name = briefed.get(key);
        queue(SUBMISSION, key, "Saved submission", name);
        if (name != null) {
          removeSavedSubmission(key);
        }
      }
    } catch (IOException | UncheckedIOException e) {
      noteProblem("Couldn't read saved submissions. Check the Pending folder in the vault.");
    }
  }

  void retain(BriefService.Request request, String reason) throws IOException {
    String key = intake.save(request);
    String title =
        request.title() == null || request.title().isBlank()
            ? "Saved submission"
            : request.title().replaceAll("\\p{Cntrl}+", " ").strip();
    items.addFailed(SUBMISSION, key, title, reason, clock.instant());
  }

  void completeSubmission(String key, String url, String name) throws IOException {
    items.markExistingDone(SUBMISSION, key, name, clock.instant());
    reconcileLink(url, name);
    intake.remove(key);
  }

  private void reconcileLink(String url, String name) {
    if (url != null && !url.isBlank()) {
      String source = url.strip();
      var video = YouTubeLinks.videoId(source);
      if (video.isPresent()) {
        items.markExistingDone(PLAYLIST, video.get(), name, clock.instant());
      } else {
        items.markExistingDone(INBOX_LINK, source, name, clock.instant());
      }
    }
  }

  private void removeSavedSubmission(String key) {
    try {
      intake.remove(key);
    } catch (IOException e) {
      noteProblem("A completed submission still has a recovery copy in Pending.");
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
      BriefService.Request submitted =
          SUBMISSION.equals(item.channel()) ? intake.submission(item.itemKey()) : null;
      String name =
          switch (item.channel()) {
            case PLAYLIST -> {
              String videoId = YouTubeLinks.requireVideoId(item.itemKey());
              yield briefs.create(
                  new BriefService.Request("https://www.youtube.com/watch?v=" + videoId, "", ""));
            }
            case CLIPPER -> briefs.createArticle(readClip(clip));
            case SUBMISSION -> briefs.create(submitted, item.itemKey());
            default -> throw new IllegalStateException("Unknown research intake channel");
          };
      items.markDone(item.id(), name, clock.instant());
      if (submitted != null) {
        reconcileLink(submitted.link(), name);
        removeSavedSubmission(item.itemKey());
      } else if (CLIPPER.equals(item.channel())) {
        reconcileLink(item.itemKey(), name);
      }
      return true;
    } catch (TranscriptUnavailableException e) {
      log.info("Run now: transcript unavailable for item {}: {}", item.id(), e.reason());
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

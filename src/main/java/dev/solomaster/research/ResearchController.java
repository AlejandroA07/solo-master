package dev.solomaster.research;

import java.io.IOException;
import java.io.UncheckedIOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.ModelAndView;

/** Research slice 1 pages: new research and the brief view. Anonymous, loopback only. */
@Controller
@RequestMapping("/research")
class ResearchController {

  private static final Logger log = LoggerFactory.getLogger(ResearchController.class);

  private final BriefService briefs;
  private final ResearchVault vault;
  private final InboxRun inbox;

  ResearchController(BriefService briefs, ResearchVault vault, InboxRun inbox) {
    this.briefs = briefs;
    this.vault = vault;
    this.inbox = inbox;
  }

  @GetMapping("/new")
  ModelAndView newResearch() {
    return form(new BriefService.Request("", "", ""), null, HttpStatus.OK);
  }

  @PostMapping
  ModelAndView create(
      @RequestParam(defaultValue = "") String link,
      @RequestParam(defaultValue = "") String title,
      @RequestParam(defaultValue = "") String text) {
    BriefService.Request request = new BriefService.Request(link, title, text);
    if (!vault.isConfigured()) {
      return form(
          request,
          "The vault path is not configured. Set SOLOMASTER_VAULT_PATH to your Obsidian vault.",
          HttpStatus.SERVICE_UNAVAILABLE);
    }
    try {
      String key = ResearchIntake.submissionKey(request);
      String name = briefs.create(request, key);
      try {
        inbox.completeSubmission(key, link, name);
      } catch (IOException | DataAccessException e) {
        // The vault brief is already saved. Run now can reconcile it later.
        log.warn("Could not update the Research inbox after writing a brief");
      }
      return new ModelAndView("redirect:/research/briefs/" + name);
    } catch (ResearchInputException e) {
      return form(request, e.getMessage(), HttpStatus.BAD_REQUEST);
    } catch (TranscriptUnavailableException e) {
      log.info("Transcript unavailable: {}", e.reason());
      String message =
          "Couldn't get captions for this video. Paste its transcript below to try again.";
      return retain(request, message, message, HttpStatus.UNPROCESSABLE_CONTENT);
    } catch (ModelUnavailableException e) {
      String message = "No model could write the brief.";
      ModelAndView page =
          retain(
              request,
              message,
              message + "\n" + String.join("\n", e.failures()),
              HttpStatus.SERVICE_UNAVAILABLE);
      page.addObject("modelFailures", e.failures());
      return page;
    } catch (UncheckedIOException e) {
      String message = "The brief could not be saved. Check the vault and try again.";
      return retain(request, message, message, HttpStatus.SERVICE_UNAVAILABLE);
    }
  }

  private ModelAndView retain(
      BriefService.Request request, String message, String reason, HttpStatus status) {
    ModelAndView page = form(request, message, status);
    try {
      inbox.retain(request, reason);
      page.addObject("savedForRetry", true);
    } catch (IOException | UncheckedIOException | DataAccessException | IllegalStateException e) {
      page.addObject(
          "retryStorageProblem",
          "Couldn't confirm the inbox save. Copy your draft or retry from this page.");
    }
    return page;
  }

  @GetMapping("/briefs/{name}")
  ModelAndView brief(@PathVariable String name) {
    String markdown =
        vault.readBrief(name).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    ModelMap model = new ModelMap();
    model.put("name", name);
    model.put("markdown", markdown);
    model.put("obsidianUri", vault.obsidianUri(name));
    return new ModelAndView("research/brief", model);
  }

  private static ModelAndView form(BriefService.Request request, String error, HttpStatus status) {
    ModelMap model = new ModelMap();
    model.put("request", request);
    model.put("error", error);
    model.put("maxText", BriefService.MAX_TEXT_LENGTH);
    return new ModelAndView("research/new", model, status);
  }
}

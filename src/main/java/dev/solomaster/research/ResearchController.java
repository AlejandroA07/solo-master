package dev.solomaster.research;

import dev.solomaster.learning.Drafts;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.Arrays;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

/** Research creation and review for the single local learner on loopback. */
@Controller
@RequestMapping("/research")
class ResearchController {

  private static final Logger log = LoggerFactory.getLogger(ResearchController.class);
  private static final int REVIEW_PAGE_SIZE = 50;

  private final BriefService briefs;
  private final ResearchVault vault;
  private final InboxRun inbox;
  private final Drafts drafts;
  private final BriefDiscussion discussion;

  ResearchController(
      BriefService briefs,
      ResearchVault vault,
      InboxRun inbox,
      Drafts drafts,
      BriefDiscussion discussion) {
    this.briefs = briefs;
    this.vault = vault;
    this.inbox = inbox;
    this.drafts = drafts;
    this.discussion = discussion;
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
    return briefPage(name, null, HttpStatus.OK);
  }

  @GetMapping("/briefs")
  ModelAndView reviews(
      @RequestParam(defaultValue = "all") String decision,
      @RequestParam(required = false) String before) {
    if (before != null && !ResearchVault.isBriefName(before)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
    BriefReview.Decision filter = decision.equals("all") ? null : requireDecision(decision);
    var cards = vault.reviews(filter, before, REVIEW_PAGE_SIZE + 1);
    boolean more = cards.size() > REVIEW_PAGE_SIZE;
    var page = new ModelAndView("research/briefs");
    page.addObject("cards", more ? cards.subList(0, REVIEW_PAGE_SIZE) : cards);
    page.addObject("decisions", Arrays.asList(BriefReview.Decision.values()));
    page.addObject("filter", decision);
    page.addObject("next", more ? cards.get(REVIEW_PAGE_SIZE - 1).name() : null);
    return page;
  }

  @PostMapping("/briefs/{name}/review")
  ModelAndView saveReview(
      @PathVariable String name, @RequestParam String decision, @RequestParam String version) {
    if (!ResearchVault.isBriefName(name) || !version.matches("[a-f0-9]{64}")) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
    ResearchVault.EditResult saved;
    try {
      saved = vault.review(name, version, requireDecision(decision));
    } catch (ResearchInputException e) {
      return briefPage(name, e.getMessage(), HttpStatus.CONFLICT);
    }
    return switch (saved) {
      case MISSING -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
      case CHANGED ->
          briefPage(
              name,
              "This brief changed since you opened it. Review the current version and try again.",
              HttpStatus.CONFLICT);
      case SAVED -> {
        var redirect = new RedirectView("/research/briefs/" + name, true);
        redirect.setStatusCode(HttpStatus.SEE_OTHER);
        yield new ModelAndView(redirect);
      }
    };
  }

  @PostMapping("/briefs/{name}/discussion")
  ModelAndView discuss(
      @PathVariable String name, @RequestParam String version, @RequestParam String question) {
    if (!ResearchVault.isBriefName(name)
        || !version.matches("[a-f0-9]{64}")
        || question.length() > BriefDiscussion.MAX_QUESTION
        || question.indexOf(0) >= 0) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
    String markdown =
        vault.readBrief(name).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    String prompt = question.replace("\r\n", "\n").strip();
    if (prompt.isBlank()) {
      return discussionPage(
          name, markdown, question, "", "Enter a follow-up question.", HttpStatus.BAD_REQUEST);
    }
    if (!version.equals(BriefService.sha256(markdown))) {
      return discussionPage(
          name,
          markdown,
          question,
          "",
          "The brief changed. Read the current version and try again.",
          HttpStatus.CONFLICT);
    }
    BriefDiscussion.Turn result;
    try {
      result = discussion.ask(name, version, markdown, prompt);
    } catch (ModelUnavailableException e) {
      return discussionPage(
          name,
          markdown,
          question,
          "",
          "No Research model could answer. Your question is still here to retry.",
          HttpStatus.SERVICE_UNAVAILABLE);
    }
    return switch (result.status()) {
      case SAVED -> {
        var redirect = new RedirectView("/research/briefs/" + name + "#discussion", true);
        redirect.setStatusCode(HttpStatus.SEE_OTHER);
        yield new ModelAndView(redirect);
      }
      case BUSY ->
          discussionPage(
              name,
              markdown,
              question,
              "",
              "Another brief discussion is waiting for a reply.",
              HttpStatus.CONFLICT);
      case CHANGED ->
          discussionPage(
              name,
              markdown,
              question,
              result.answer(),
              "The brief changed while the model was answering. Copy the reply below before continuing.",
              HttpStatus.CONFLICT);
      case UNWRITABLE ->
          discussionPage(
              name,
              markdown,
              question,
              result.answer(),
              "The reply could not be saved to the vault. Copy it below.",
              HttpStatus.SERVICE_UNAVAILABLE);
    };
  }

  private ModelAndView discussionPage(
      String name,
      String snapshot,
      String question,
      String answer,
      String problem,
      HttpStatus status) {
    String markdown;
    try {
      markdown = vault.readBrief(name).orElse(snapshot);
    } catch (UncheckedIOException e) {
      markdown = snapshot;
    }
    return briefPage(name, markdown, null, status)
        .addObject("discussionQuestion", question)
        .addObject("discussionReply", answer)
        .addObject("discussionProblem", problem);
  }

  @PostMapping("/briefs/{name}/verification")
  ModelAndView verifyClaim(
      @PathVariable String name,
      @RequestParam String version,
      @RequestParam String claim,
      @RequestParam String source,
      @RequestParam String location,
      @RequestParam String finding,
      @RequestParam String evidence,
      @RequestParam String uncertainty) {
    var entry =
        new BriefVerification.Entry(claim, source, location, finding, evidence, uncertainty);
    if (!ResearchVault.isBriefName(name) || !version.matches("[a-f0-9]{64}") || !entry.valid()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
    String markdown =
        vault.readBrief(name).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    if (!version.equals(BriefService.sha256(markdown))) {
      return verificationProblem(
          name,
          entry,
          "The brief changed. Review the current version and try again.",
          HttpStatus.CONFLICT);
    }
    String body = claimBody(markdown);
    var review = new BriefReview(body);
    if (!review.containsExcerpt(body, entry.selectedClaim())) {
      return verificationProblem(
          name, entry, "Copy a claim from the body of this brief.", HttpStatus.BAD_REQUEST);
    }
    String citation =
        source.equals("original")
            ? review.sourceUrl()
            : vault
                .sourceObsidianUri(name)
                .map(uri -> ResearchVault.FOLDER + "/Sources/" + name)
                .orElse(null);
    if (citation == null) {
      return verificationProblem(
          name, entry, "The selected source is unavailable.", HttpStatus.BAD_REQUEST);
    }
    ResearchVault.EditResult saved;
    try {
      saved =
          vault.updateBrief(
              name,
              version,
              original -> BriefVerification.append(original, LocalDate.now(), entry, citation));
    } catch (ResearchInputException e) {
      return verificationProblem(name, entry, e.getMessage(), HttpStatus.CONFLICT);
    } catch (UncheckedIOException e) {
      return briefPage(name, markdown, null, HttpStatus.SERVICE_UNAVAILABLE)
          .addObject("submittedCheck", entry)
          .addObject("verificationProblem", "The verification could not be saved to the vault.");
    }
    return switch (saved) {
      case MISSING -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
      case CHANGED ->
          verificationProblem(
              name,
              entry,
              "The brief changed. Review the current version and try again.",
              HttpStatus.CONFLICT);
      case SAVED -> {
        var redirect = new RedirectView("/research/briefs/" + name + "#verification", true);
        redirect.setStatusCode(HttpStatus.SEE_OTHER);
        yield new ModelAndView(redirect);
      }
    };
  }

  private ModelAndView verificationProblem(
      String name, BriefVerification.Entry entry, String problem, HttpStatus status) {
    return briefPage(name, null, status)
        .addObject("submittedCheck", entry)
        .addObject("verificationProblem", problem);
  }

  private static String claimBody(String markdown) {
    return BriefVerification.view(BriefDiscussion.view(markdown).brief()).brief();
  }

  @PostMapping("/briefs/{name}/draft")
  ModelAndView proposeExercise(
      @PathVariable String name, @RequestParam String version, @RequestParam String excerpt) {
    if (!ResearchVault.isBriefName(name)
        || !version.matches("[a-f0-9]{64}")
        || excerpt.length() > 1000
        || excerpt.indexOf(0) >= 0) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
    String markdown =
        vault.readBrief(name).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    String body = claimBody(markdown);
    var review = new BriefReview(body);
    var summary = review.summary(name);
    String claim = excerpt.replace("\r\n", "\n").strip();
    if (!version.equals(BriefService.sha256(markdown))
        || !summary.editable()
        || summary.decision() == BriefReview.Decision.UNREVIEWED) {
      return briefPage(
              name, "A current, reviewed brief is required to create a draft.", HttpStatus.CONFLICT)
          .addObject("draftExcerpt", excerpt);
    }
    if (claim.isBlank() || !review.containsExcerpt(body, claim)) {
      return briefPage(
              name, "Copy a short excerpt from the body of this brief.", HttpStatus.BAD_REQUEST)
          .addObject("draftExcerpt", excerpt);
    }
    long id;
    try {
      id = drafts.propose(name, summary.title(), claim);
    } catch (IllegalArgumentException e) {
      return briefPage(
              name,
              "Check the brief title and excerpt before creating the draft.",
              HttpStatus.BAD_REQUEST)
          .addObject("draftExcerpt", excerpt);
    } catch (DataAccessException e) {
      return briefPage(
              name,
              "Draft storage is unavailable. Try again with the excerpt below.",
              HttpStatus.SERVICE_UNAVAILABLE)
          .addObject("draftExcerpt", excerpt);
    }
    var redirect = new RedirectView("/#drafts/" + id, true);
    redirect.setStatusCode(HttpStatus.SEE_OTHER);
    return new ModelAndView(redirect);
  }

  @ExceptionHandler(UncheckedIOException.class)
  ModelAndView briefStorageUnavailable() {
    var page = new ModelAndView("research/briefs", new ModelMap(), HttpStatus.SERVICE_UNAVAILABLE);
    page.addObject("problem", "Brief storage is unavailable. Check the configured Obsidian vault.");
    return page;
  }

  private ModelAndView briefPage(String name, String problem, HttpStatus status) {
    String markdown =
        vault.readBrief(name).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    return briefPage(name, markdown, problem, status);
  }

  private ModelAndView briefPage(String name, String markdown, String problem, HttpStatus status) {
    ModelMap model = new ModelMap();
    var view = BriefDiscussion.view(markdown);
    model.put("name", name);
    var verification = BriefVerification.view(view.brief());
    var review = new BriefReview(markdown);
    model.put("markdown", verification.brief());
    model.put("discussionHistory", view.discussion());
    model.put("verificationHistory", verification.verification());
    model.put("originalSource", review.sourceUrl());
    model.put("savedSource", vault.sourceObsidianUri(name).orElse(null));
    model.put("findings", BriefVerification.Finding.values());
    model.put("maxClaim", BriefVerification.MAX_CLAIM);
    model.put("maxLocation", BriefVerification.MAX_LOCATION);
    model.put("maxNotes", BriefVerification.MAX_NOTES);
    model.put("maxQuestion", BriefDiscussion.MAX_QUESTION);
    model.put("obsidianUri", vault.obsidianUri(name));
    model.put("review", review.summary(name));
    model.put("decisions", Arrays.asList(BriefReview.Decision.values()));
    model.put("version", BriefService.sha256(markdown));
    model.put("problem", problem);
    return new ModelAndView("research/brief", model, status);
  }

  private static BriefReview.Decision requireDecision(String key) {
    return BriefReview.Decision.fromKey(key)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST));
  }

  private static ModelAndView form(BriefService.Request request, String error, HttpStatus status) {
    ModelMap model = new ModelMap();
    model.put("request", request);
    model.put("error", error);
    model.put("maxText", BriefService.MAX_TEXT_LENGTH);
    return new ModelAndView("research/new", model, status);
  }
}

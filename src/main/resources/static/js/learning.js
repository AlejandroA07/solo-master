'use strict';

const $ = (selector) => document.querySelector(selector);
const main = $('main');
const modal = $('dialog');
let lesson, day, summary, currentPage, toastTimer;
const paths = {
  arrow: 'M4 12h16m-6-6 6 6-6 6',
  next: 'm9 6 6 6-6 6',
  back: 'm15 6-6 6 6 6',
  plus: 'M12 5v14M5 12h14',
  close: 'M6 6l12 12M6 18 18 6',
  study: 'M12 6Q7 3 2 5v14q5-2 10 1 5-3 10-1V5q-5-2-10 1v14',
  exercise: 'm7 7-5 5 5 5M17 7l5 5-5 5M14 4l-4 16',
  check:
    'M9 5H6a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7a2 2 0 0 0-2-2h-3M9 3h6v4H9zM8 14l3 3 5-6',
  type: 'M2 5h20v14H2zM5 9h.1m3.4 0h.1m3.4 0h.1m3.4 0h.1m3.4 0h.1M5 12h.1m3.4 0h.1m3.4 0h.1m3.4 0h.1m3.4 0h.1M8 15h8',
  time: 'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M12 7v5l3 2',
  done: 'm5 12 4 4L19 6',
  note: 'M12 4H5a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-7M9 15l4-1 9-9-3-3-9 9z',
  database: 'M3 6a9 3.5 0 1 0 18 0 9 3.5 0 1 0-18 0v12a9 3.5 0 1 0 18 0V6M3 12a9 3.5 0 0 0 18 0',
  calendar: 'M5 5h14q2 0 2 2v12q0 2-2 2H5q-2 0-2-2V7q0-2 2-2M3 10h18M8 3v4m8-4v4',
};
const icon = (name) =>
  `<svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="${paths[name]}"/></svg>`;
const escape = (value) =>
  String(value).replace(
    /[&<>"']/g,
    (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c],
  );
const date = (iso, options = { day: 'numeric', month: 'short' }, offset = 0) => {
  const d = new Date(iso.slice(0, 10) + 'T12:00:00Z');
  d.setUTCDate(d.getUTCDate() + offset);
  return d.toLocaleDateString('en-GB', { ...options, timeZone: 'UTC' });
};
const formatDay = (iso) => date(iso, { weekday: 'long', day: 'numeric', month: 'long' });
const labels = { study: 'Study', exercise: 'Practise', check: 'Quick check', type: 'Just type' };
const minutes = { study: 3, exercise: 4, check: 2, type: 1 };
const stages = () =>
  lesson.id === 7 ? ['check', 'study', 'exercise', 'type'] : Object.keys(labels);
const nextStage = () => stages().find((key) => !day.done.includes(key)) || 'finish';
const link = (stage, id = lesson.id) => '#' + stage + '/' + id;
const period = (id) => (id === 0 ? 'Warm-up' : id === 8 ? 'Follow-up' : 'Day ' + id + ' of 7');
const button = (text, to, style = 'primary') => `<a class="btn ${style}" href="${to}">${text}</a>`;
const quickNote = () =>
  `<button type="button" class="btn ghost" data-note>${icon('note')}Quick note</button>`;

function toast(message) {
  clearTimeout(toastTimer);
  $('#toast').textContent = message;
  $('#toast').hidden = false;
  toastTimer = setTimeout(() => ($('#toast').hidden = true), 3400);
}

async function api(route, body) {
  const res = await fetch(
    '/learning/api/' + route,
    body === undefined
      ? {}
      : {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', 'X-Solo-Master': '1' },
          body: JSON.stringify(body),
        },
  );
  if (res.status === 409) return { conflict: await res.json() };
  if (!res.ok)
    throw new Error(
      res.status === 400
        ? 'Check your entry and try again.'
        : 'Could not reach local storage. Please retry.',
    );
  const result = await res.text();
  return result ? JSON.parse(result) : null;
}

function setSession(data) {
  lesson = data;
  summary = data.summary;
  day = summary.days[data.id];
}
async function submit(stage, answer, seconds = 0, mistakes = 0) {
  const id = lesson.id;
  const feedback = await api('attempt', { lesson: id, stage, answer, seconds, mistakes });
  const data = await api('session?lesson=' + id);
  if (lesson.id === id) setSession(data);
  return feedback;
}
function heading(title, sub) {
  return `<div class="pageTitle"><div><h1 data-testid="home-heading">${escape(title)}</h1><p>${escape(sub)}</p></div>${quickNote()}</div>`;
}
function ring(value) {
  return `<div class="ring" role="progressbar" aria-label="Daily goal" aria-valuenow="${value}" aria-valuemin="0" aria-valuemax="100">
    <svg viewBox="0 0 120 120" aria-hidden="true"><circle cx="60" cy="60" r="52"/>
    <circle class="arc" cx="60" cy="60" r="52" pathLength="100" stroke-dasharray="${value} 100" transform="rotate(-90 60 60)"/></svg>
    <div><b>${value}%</b><span>Daily goal</span></div></div>`;
}
function courseCard() {
  const start = summary.start;
  return `<aside class="card course">
    <div class="kicker">${icon('database')} Weekly course</div>
    <h2>Database essentials</h2>
    <p>${date(start)} – ${date(start, undefined, 6)}</p>
    <div class="row small"><span>Course progress</span><strong>${summary.percent}%</strong></div>
    <progress aria-label="Course progress" value="${summary.percent}" max="100"></progress>
    <div class="days">${summary.days
      .slice(1, 8)
      .map(
        (
          d,
        ) => `<a href="${link('day', d.id)}" class="${d.id === day.id ? 'chosen' : ''}" aria-label="${date(start, { weekday: 'long' }, d.id - 1)}, ${escape(d.title)}, ${d.percent}%">
       ${date(start, { weekday: 'short' }, d.id - 1)}<b class="${d.percent === 100 ? 'complete' : ''}">${d.percent === 100 ? icon('done') : date(start, { day: 'numeric' }, d.id - 1)}</b></a>`,
      )
      .join('')}</div>
    ${button('View course ' + icon('arrow'), '#week', 'soft')}</aside>`;
}
function routine() {
  const titles = {
    study: Object.keys(lesson.terms).slice(0, 3).join(' · '),
    exercise: 'Solve a problem with ' + lesson.exercise.table,
    check: 'Explain your answer in your own words',
    type: 'Copy a passage or practise SQL symbols',
  };
  return `<section class="card routine"><div class="row"><h2>${lesson.id === 0 ? 'Warm-up routine' : 'Today’s routine'}</h2><span class="time">${icon('time')} 10 min</span></div>
  ${stages()
    .map(
      (
        stage,
      ) => `<a href="${link(stage)}" class="activity ${stage}"><span class="tile">${icon(stage)}</span><div><strong>${labels[stage]}</strong><small>${escape(titles[stage])}</small></div>
  ${day.done.includes(stage) ? '<span class="complete">' + icon('done') + ' Done</span>' : '<small>' + minutes[stage] + ' min</small>'}${icon('next')}</a>`,
    )
    .join('')}</section>`;
}
function home(adaptive = false, java = null) {
  const check = adaptive ? summary.plan.check : null;
  const practice = adaptive ? summary.plan.practice : null;
  const finished = day.percent === 100,
    preview = lesson.id === 0,
    action = finished
      ? 'Review session'
      : day.percent
        ? 'Continue'
        : preview
          ? 'Start warm-up'
          : 'Start session';
  const today =
    day.id === summary.current
      ? formatDay(summary.today)
      : date(summary.start, { weekday: 'long', day: 'numeric', month: 'long' }, day.id - 1);
  const back = lesson.id === summary.current && summary.returning;
  const sub = back
    ? 'Welcome back. Start with a short review, then pick up where you left off.'
    : lesson.subtitle;
  return (
    heading(adaptive || lesson.id === summary.current ? 'Today' : period(lesson.id), today) +
    `<section class="hero"><div><div class="kicker"><i></i> SQL basics <span> / </span> ${period(day.id)}</div>
    <h2>${check ? 'Review ' + escape(check.skill.toLowerCase()) : finished ? 'Daily goal complete' : escape(day.title)}</h2>
    <p>${check ? `Due ${date(check.due)}. Try a fresh check before opening practice.`
        : finished ? 'You finished all four activities. Review what you learned or try a longer challenge.' : escape(sub)}</p>
    <div class="actions">
      ${check ? button('Start independent check ' + icon('arrow'), check.variant ? '#sql-review/' + escape(check.variant) : link('review', check.lesson)) : ''}
      ${button(action + ' ' + icon('arrow'), link(nextStage()), check ? 'soft' : 'primary')}
      ${button(icon('type') + ' Just type', link('typing'), 'ghost')}
    </div></div>${ring(day.percent)}</section>
    ${adaptive && !check && summary.review ? `<section class="card">
      <h2>SQL review due</h2><p>The prepared checks for this skill have been seen.</p>
      ${button('Open SQL review sets', '#sql-reviews', 'soft')}</section>` : ''}
    ${java?.due && java.due <= summary.today && java.checkPassed === null ? `<section class="card">
      <h2>Java check due</h2>${button('Check loop boundaries', '#java', 'soft')}</section>` : ''}
    ${practice ? `<section class="card today-practice"><h2>Suggested practice</h2>
      <p>Revisit ${escape(practice.skill.toLowerCase())} after a missed answer on ${date(practice.missedOn)}.</p>
      ${button('Practise ' + escape(summary.days[practice.lesson].title.toLowerCase()), link('exercise', practice.lesson), 'soft')}
    </section>` : ''}
    <div class="grid">${routine()}${courseCard()}</div>
    <div class="bottom">${preview ? 'Warm-up progress stays separate from your seven-day course.' : day.id === 8 ? 'Follow-up practice keeps your course history intact.' : 'Extra practice is optional and keeps your daily goal at 100%.'}
    ${button('Go further · +20 min ' + icon('arrow'), link('extra'), 'plain')}</div>`
  );
}
async function week() {
  const [notes, words] = await Promise.all([
    api('notes').catch(() => null),
    api('words').catch(() => null),
  ]);
  const suggestions = notes?.filter((n) => n.text.includes('#next-week'));
  const { start, days, skills, review, gaps } = summary;
  return (
    heading(
      'Database essentials',
      date(start) + ' – ' + date(start, undefined, 6) + ' · ' + summary.percent + '% complete',
    ) +
    `<div class="grid"><div class="stack"><section class="card routine"><div class="row"><h2>Your seven sessions</h2>${icon('calendar')}</div>
    ${days
      .slice(1, 8)
      .map(
        (d) =>
          `<a class="activity" href="${link('day', d.id)}"><span class="tile">${d.id}</span><div><strong>${escape(d.title)}</strong><small>${date(start, { weekday: 'long' }, d.id - 1)}</small></div><small>${d.percent}%</small>${icon('next')}</a>`,
      )
      .join('')}
    <div class="actions">${button('Warm-up', '#day/0', 'soft')}${button('Follow-up', '#day/8', 'soft')}</div></section>
    <section class="card"><h2>Typing practice</h2><p>First completed attempt per passage, including the warm-up.</p>
    ${summary.typing.map((t) => `<div class="row skill"><strong>${escape(t.name)}</strong><small>${t.passages ? t.wpm + ' wpm · ' + t.mistakes + ' slips' : 'No passages yet'}</small></div>`).join('')}</section></div>
    <div class="stack"><section class="card"><h2>Independent checks</h2><p>One fresh answer and two later successes without help. Copying earns practice credit only.</p>
    ${skills.map((s) => `<div class="row skill"><strong>${escape(s.name)}</strong><small>${s.successes === 3 ? 'Mastered' : s.successes + ' / 3'}</small></div>${s.due ? '<p>Review from ' + date(s.due) + '</p>' : ''}`).join('')}
    <div class="actions">${button('Open skill map', '#skills', 'soft')}</div></section>
    <section class="card"><h2>Week in review</h2><p>${days.slice(1, 8).filter((d) => d.percent === 100).length} of 7 sessions finished. ${gaps.length ? 'Revisit ' + escape(gaps.join(' and ').toLowerCase()) + '.' : 'Missed days are never scored as mistakes.'}</p>
    <p>${review ? 'Next review · ' + escape(review) : 'Monday’s follow-up is ready offline.'}</p>
    ${summary.missed ? '<p>Days away · ' + summary.missed + '. Your daily goal stays at ten minutes.</p>' : ''}
    ${
      words?.approved.length
        ? '<p>Approved for practice · ' +
          words.approved
            .slice(0, 4)
            .map((w) => escape(w.term))
            .join(', ') +
          '</p>'
        : ''
    }
    ${
      suggestions?.length
        ? '<p>For next week · ' +
          suggestions
            .slice(0, 3)
            .map((n) => escape(n.text.replace('#next-week', '').trim().slice(0, 90)))
            .join(' · ') +
          '</p>'
        : ''
    }
    ${button('Notes for next week ' + icon('arrow'), '#notes', 'plain')}</section>
    <section class="card"><div class="kicker">Pilot course</div><p>Prepared English practice. Cross-check the examples with the linked references. New material remains a draft until reviewed.</p></section></div></div>`
  );
}

async function skillMap(selected) {
  const { today, skills, labs } = await api('skills');
  const cards = skills.map(({ skill, firstLesson, freshCheck, reviewVariant, attempts }) => {
    const due = skill.due && skill.due <= today;
    const schedule = skill.due
      ? `${due ? 'Review due since' : 'Next review'} ${date(skill.due)}.`
      : skill.successes === 3 ? '' : 'Start with a fresh check to schedule a review.';
    const recent = attempts.map((attempt) => {
      const variant = attempt.stage.startsWith('review-');
      const source = attempt.stage === 'exercise' ? 'Practice' : 'Check';
      const help = source === 'Practice' ? '' : attempt.helped ? ' · Aided or repeated' : ' · Independent';
      const path = variant ? '#sql-review/' + escape(attempt.stage.slice('review-'.length)) : link(attempt.stage, attempt.lesson);
      return `<li><a href="${path}">${escape(attempt.title)} · ${source}</a>
        <small>${date(attempt.day)} · ${escape(attempt.outcome)}${help}</small></li>`;
    }).join('');
    const action = freshCheck !== null && (!skill.due || due) && skill.successes < 3
      ? button(due ? 'Open due check' : 'Try a fresh check', link('check', freshCheck), 'soft')
      : button('Open practice', link('exercise', firstLesson), 'soft');
    return `<section class="card"><div class="row"><h2>${escape(skill.name)}</h2>
      <strong>${skill.successes === 3 ? 'Mastered' : `${skill.successes} of 3 independent passes`}</strong></div>
      ${schedule ? `<p>${schedule}</p>` : ''}
      ${due && freshCheck === null ? '<p>All prepared checks for this skill have been seen.</p>' : ''}
      <div class="actions">${action}
        ${reviewVariant ? button('Start fresh SQL review', '#sql-review/' + escape(reviewVariant))
          : due && freshCheck === null ? button('Open SQL review sets', '#sql-reviews', 'plain') : ''}</div>
      ${attempts.length
        ? `<details ${String(firstLesson) === selected ? 'open' : ''}><summary>View ${attempts.length} recorded attempt${attempts.length === 1 ? '' : 's'}</summary>
          <ul class="skill-attempts">${recent}</ul></details>`
        : '<p>No SQL attempts recorded here yet.</p>'}</section>`;
  }).join('');
  const checkpoints = { alert: 'Single alert', report: 'Morning report' };
  const labRows = Object.entries(checkpoints).map(([key, title]) => {
    const lab = labs.find((entry) => entry.checkpoint === key);
    const status = lab?.completed ? 'Passed' : lab ? 'Checked' : 'Not checked';
    return `<div class="row skill"><a href="/learning/labs#${key}">${title}</a><small>${status}</small></div>`;
  }).join('');
  return heading('SQL skill map', 'Your SQL practice, independent reviews and lab results.')
    + `<div class="stack">${cards}<section class="card"><h2>Developer Labs</h2>
      <p>These are practice results from your saved queries.</p>${labRows}
      <div class="actions">${button('Resume lab', '/learning/labs', 'soft')}</div></section></div>`;
}

function sqlReviewPrompt(prompt) {
  return `${dataTable(prompt.table, prompt.columns, prompt.rows)}
    ${prompt.query ? '<pre><code>' + escape(prompt.query) + '</code></pre>' : ''}`;
}

async function sqlReviewSets() {
  const sets = await api('sql-review');
  const cards = sets.map(({ key, skill, scope, questions, approved, example, exampleAnswer, explanation }) =>
    `<section class="card"><h2>${escape(skill)}</h2><p>${escape(scope)}</p>
      <p>${questions} questions in this set. Today offers one at a time when this skill is due
        and every prepared check for it has been seen.</p>
      ${approved ? '<p><strong>Approved</strong></p>' : ''}
      <details><summary>Review the rules and worked example</summary>
        ${sqlReviewPrompt(example)}<p>${escape(example.question)}</p>
        <p><strong>${escape(exampleAnswer)}</strong> · ${escape(explanation)}</p>
        ${approved ? '' : `<div class="actions">
          <button class="btn primary" type="button" data-approve-sql="${escape(key)}">Approve this set</button></div>`}
      </details>
      </section>`).join('');
  return heading('SQL review sets', 'Review and approve the question formats before they enter your schedule.')
    + `<div class="stack">${cards}${button('Back to Skills', '#skills', 'plain')}</div>`;
}

function sqlVariantView({ skill, prompt, result }) {
  const content = result
    ? `<h2>${result.correct ? 'Correct' : 'Needs practice'}</h2><p>${escape(result.explanation)}</p>`
    : prompt
      ? `${sqlReviewPrompt(prompt)}<form id="sql-variant"><fieldset>
          <legend>${escape(prompt.question)}</legend>
          ${prompt.options.map((option, index) => `<label class="choice">
            <input type="radio" name="choice" value="${index}" required>${escape(option)}</label>`).join('')}
          </fieldset><div class="actions"><button class="btn primary">Submit independent answer</button></div></form>`
      : '<p>This question is not available. Check Today for the next due activity.</p>';
  return heading('Fresh SQL review', skill)
    + `<section class="card">${content}<div class="actions">${button('Back to Today', '#today', 'plain')}</div></section>`;
}

function bindSqlVariants(id) {
  const form = $('#sql-variant');
  if (!form) return;
  form.onsubmit = (event) => {
    event.preventDefault();
    guard(event.submitter, async () => {
      await api('sql-review/' + id, { answer: new FormData(form).get('choice') });
      if (form.isConnected) await render();
    });
  };
}

function javaActivity(state) {
  const { approved, practicePassed, due, checkPassed, question, feedback } = state;
  const action = !approved ? 'approve' : !practicePassed ? 'practice' : !due ? 'schedule' : 'check';
  const prompt = question
    ? `<pre>${escape(question.code)}</pre><p>${escape(question.prompt)}</p>`
    : '';
  const choices = question && approved ? `<fieldset><legend>Choose the loop boundary</legend>
    ${question.options.map((option, index) => `<label class="choice">
      <input type="radio" name="choice" value="${index}" required>${escape(option)}</label>`).join('')}
    </fieldset><label>Explain aloud or write your reasoning here
      <textarea maxlength="1000" rows="2"></textarea></label>` : '';
  const ticket = approved && !due ? `<p>Open
    <code>tickets/003-loop-boundary.md</code> in the Job Desk checkout (<code>agentic-coding-practice</code>). Fix the loop and run all
    four cases in the ticket before scheduling the independent check.</p>` : '';
  const form = (label) => `<form id="java-review" data-action="${action}">${choices}
    <div class="actions"><button class="btn primary">${label}</button></div></form>`;
  let content;
  if (!approved) {
    content = `<h2>Review activity draft</h2>${prompt}
      <p>The follow-up checks adjacent array elements using a fresh example two days after your Job Desk practice.</p>
      ${form('Approve Java activity')}`;
  } else if (!practicePassed) {
    content = `<h2>Explain the boundary</h2>${prompt}${form('Check my answer')}${ticket}`;
  } else if (!due) {
    content = `<h2>Fix the Job Desk loop</h2>${ticket}${form('I ran all four cases. Schedule my check.')}`;
  } else if (checkPassed !== null) {
    content = `<h2>${checkPassed ? 'Independent check passed' : 'Boundary needs more practice'}</h2>`;
  } else if (question) {
    content = `<h2>Independent check</h2>${prompt}${form('Submit my answer')}`;
  } else {
    content = `<h2>Follow-up scheduled</h2><p>Return on ${date(due)} for a fresh question.</p>`;
  }
  return heading('Off-by-one errors', 'Trace a Java loop, fix its boundary and check your understanding later.')
    + `<section class="card">${content}<p role="status">${feedback ? escape(feedback) : ''}</p></section>`;
}

function bindJavaActivity() {
  const form = $('#java-review');
  if (!form) return;
  form.onsubmit = (event) => {
    event.preventDefault();
    guard(event.submitter, async () => {
      const choice = new FormData(form).get('choice');
      const state = await api('java', { action: form.dataset.action, choice: choice === null ? null : Number(choice) });
      if (!form.isConnected) return;
      main.innerHTML = javaActivity(state);
      main.focus({ preventScroll: true });
      bindJavaActivity();
    });
  };
}

const draftLabels = { draft: 'Needs review', approved: 'Approved practice', rejected: 'Rejected' };
const briefSource = (draft) => `<a href="/research/briefs/${encodeURIComponent(draft.sourceName)}">${escape(draft.sourceTitle)}</a>`;

async function exerciseDrafts(id) {
  if (!id) {
    const items = await api('drafts');
    const groups = Object.entries(draftLabels).map(([status, title]) => {
      const entries = items.filter((draft) => draft.status === status);
      if (!entries.length) return '';
      return `<section class="card"><h2>${title}</h2><ul class="skill-attempts">${entries.map((draft) =>
        `<li><a href="#${status === 'approved' ? 'draft-practice' : 'drafts'}/${draft.id}">${escape(draft.question || draft.excerpt)}</a>
        <small>${escape(draft.sourceTitle)}</small></li>`).join('')}</ul></section>`;
    }).join('');
    return heading('Exercise drafts', 'Review a claim and write a question before adding it to practice.')
      + (groups ? `<div class="stack">${groups}</div>`
        : '<section class="card"><p>No drafts yet. <a href="/research/briefs">Open a reviewed Research brief</a> to create one.</p></section>');
  }
  const draft = await api('drafts/' + id);
  const active = draft.status === 'draft';
  return heading(draftLabels[draft.status], 'Read the source before deciding what you want to recall.')
    + `<div class="workspace stack"><section class="card">
      <p>Source brief · ${briefSource(draft)}</p>
      <blockquote class="example">${escape(draft.excerpt)}</blockquote>
      <form id="draft-review" data-revision="${draft.revision}">
        <label>Practice question<textarea name="question" maxlength="1000" rows="3" ${active ? '' : 'readonly'}>${escape(draft.question)}</textarea></label>
        <label>Example answer<textarea name="answer" maxlength="4000" rows="5" ${active ? '' : 'readonly'}>${escape(draft.answer)}</textarea></label>
        <p id="draft-feedback" role="status"></p>
        <div class="actions">
          ${active ? '<button class="btn primary" value="approve">Approve for practice</button>'
            + '<button class="btn soft" value="save">Save draft</button><button class="btn ghost" value="reject">Reject</button>'
            : draft.status === 'rejected' ? '<button class="btn soft" value="reopen">Reopen draft</button>'
            : button('Open exercise', '#draft-practice/' + id)}
          ${button('All drafts', '#drafts', 'plain')}
        </div>
      </form></section></div>`;
}

function bindDraftReview(id) {
  const form = $('#draft-review');
  if (!form) return;
  form.onsubmit = (event) => {
    event.preventDefault();
    const submitter = event.submitter;
    if (!submitter || form.dataset.saving) return;
    const question = form.elements.question.value.trim();
    const answer = form.elements.answer.value.trim();
    if (submitter.value === 'approve' && (!question || !answer)) {
      $('#draft-feedback').textContent = 'Write both a question and an example answer before approving.';
      return;
    }
    guard(submitter, async () => {
      form.dataset.saving = 'true';
      try {
        const saved = await api('drafts/' + id, {
          action: submitter.value, revision: Number(form.dataset.revision), question, answer,
        });
        if (!form.isConnected) return;
        if (saved.conflict) {
          $('#draft-feedback').textContent = 'This draft changed. Copy your edits before reopening it.';
        } else if (saved.status === 'approved') {
          location.hash = 'draft-practice/' + id;
        } else if (submitter.value === 'save') {
          form.dataset.revision = saved.revision;
          $('#draft-feedback').textContent = 'Draft saved.';
        } else {
          await render();
        }
      } finally {
        delete form.dataset.saving;
      }
    });
  };
}

async function draftPractice(id) {
  const draft = await api('drafts/' + id + '/exercise');
  return heading('Practice question', 'Try an answer before revealing the example.')
    + `<div class="workspace"><section class="card">
      <p class="question">${escape(draft.question)}</p>
      <label>Your answer<textarea maxlength="4000" rows="5"></textarea></label>
      <div class="actions"><button type="button" class="btn primary" id="reveal-draft">Reveal example answer</button>
        ${button('All drafts', '#drafts', 'plain')}</div>
      <div id="draft-example" aria-live="polite" hidden>
        <h2>Reviewed example</h2><pre class="example"></pre><p>Source brief · ${briefSource(draft)}</p>
      </div>
    </section></div>`;
}

function bindDraftPractice(id) {
  $('#reveal-draft').onclick = (event) => {
    const control = event.currentTarget;
    guard(control, async () => {
      const example = await api('drafts/' + id + '/example');
      if (!control.isConnected) return;
      $('#draft-example pre').textContent = example.answer;
      $('#draft-example').hidden = false;
      control.hidden = true;
    });
  };
}

function frame(title, content) {
  return `<div class="workspace"><div class="row lead">${button(icon('back') + ' Routine', link('day'), 'plain')}${quickNote()}</div>
    <section class="card lesson"><div class="row"><div class="kicker">${period(day.id)} · ${escape(day.title)}</div><strong>${day.percent}%</strong></div>
    <progress aria-label="Session progress" max="100" value="${day.percent}"></progress><h1>${escape(title)}</h1>${content}</section></div>`;
}
const follow = () =>
  button(
    (nextStage() === 'finish' ? 'See results' : 'Continue') + ' ' + icon('arrow'),
    link(nextStage()),
  );
function study() {
  const recall =
    summary.review && day.id === summary.current
      ? summary.review === 'Reading tables'
        ? 'What is the difference between a row and a column?'
        : 'What happens to a row when the WHERE condition is false?'
      : lesson.recall;
  return frame(
    'Study the terminology',
    `<p class="question">${escape(recall)}</p>
    <p>Try saying your answer before you look.</p>
    <details id="terms"><summary>Show terms and example</summary>
      ${summary.review && day.id === summary.current ? '<p class="example">' + (summary.review === 'Reading tables' ? 'A row is one record. A column is one named field across records.' : 'WHERE keeps only rows for which its condition is true.') + '</p>' : ''}
      <dl>${Object.entries(lesson.terms)
        .map(([term, text]) => `<dt>${escape(term)}</dt><dd>${escape(text)}</dd>`)
        .join('')}</dl>
      <p class="example">${escape(lesson.example)}</p>
      <div class="actions"><button class="btn primary" id="studied">Finish study ${icon('arrow')}</button></div>
    </details>`,
  );
}
function exercise(stage) {
  const task = lesson[stage],
    check = stage === 'check',
    tried = lesson.attempts.some((a) => a.stage === stage);
  return frame(
    check ? 'Quick check' : 'Practice exercise',
    `<p>${check ? (tried ? 'You’ve seen this check. Try explaining it again for practice.' : 'Try this fresh example without help.') : 'Read the table, then predict the answer.'}</p>
    ${dataTable(task.table, task.columns, task.rows)}
    ${task.query ? '<pre><code>' + escape(task.query) + '</code></pre>' : ''}
    <form id="problem"><fieldset><legend>${escape(task.question)}</legend>
    ${task.multiple ? '<small>Select every matching row.</small>' : ''}
    ${task.options.map((opt, i) => `<label class="choice"><input name="choice" type="${task.multiple ? 'checkbox' : 'radio'}" value="${i}">${escape(opt)}</label>`).join('')}</fieldset>
    ${check ? '<label>Explain your reasoning aloud or write it here<textarea maxlength="1800" placeholder="I expect… because…"></textarea></label><small>Your explanation stays on this screen.</small>' : ''}
    <div class="actions"><button class="btn primary">Check answer</button><button type="button" class="btn soft" id="help">Show me how</button></div></form><div id="feedback" aria-live="polite"></div>`,
  );
}
async function answer(stage, help) {
  const form = $('#problem');
  const value = help ? 'help' : new FormData(form).getAll('choice').join(',');
  if (!value) return toast('Choose an answer first.');
  const result = await submit(stage, value);
  if (!form.isConnected) return;
  const good = result.correct;
  const feedback = $('#feedback');
  feedback.innerHTML = `<div class="example ${good ? 'success' : ''}"><strong>${good ? 'Correct' + (result.helped ? ' · practice' : '') : help ? 'Worked example' : 'Try once more'}</strong>
    <p>${escape(result.explanation)}</p>
    ${result.checklist.length ? '<b>Check your explanation</b><ul>' + result.checklist.map((item) => '<li>' + escape(item) + '</li>').join('') + '</ul><p>Now say it again in your own words.</p>' : ''}</div>
    <div class="actions">${good ? (currentPage === 'review' ? button('Back to Today', '#today') : follow())
      : '<button class="btn soft" id="retry">Back to the choices</button>'
        + (currentPage === 'review' ? button('Back to Today', '#today', 'plain') : '')}</div>`;
  if (good) {
    form.querySelectorAll('button,input').forEach((el) => (el.disabled = true));
    $('.lesson progress').value = day.percent;
    $('.lesson .row strong').textContent = day.percent + '%';
  } else {
    $('#retry').onclick = (e) => {
      e.preventDefault();
      form.elements.choice[0].focus();
    };
  }
  feedback.scrollIntoView({ block: 'nearest' });
}
function typing(startTyping, page, word, labTopic) {
  const lab = page === 'lab-typing';
  const long = page === 'typing' || lab;
  const sql = page === 'code';
  let passage = lesson.passage;
  if (word) passage = word.example;
  else if (lab) passage = labTopic.passage;
  else if (sql) passage = lesson.code;
  else if (long) {
    passage = [
      lesson.passage,
      lesson.example,
      ...Object.entries(lesson.terms).map(([name, text]) => name + ' - ' + text),
    ].join(' ');
  }
  const modes = { typing: 'Passage', type: 'Quick', code: 'SQL' };
  const title = word
    ? escape(word.term)
    : `<select id="topic" aria-label="Practice topic">
    ${summary.days.map((d) => `<option value="${d.id}" ${!lab && d.id === day.id ? 'selected' : ''}>${escape(d.title)}</option>`).join('')}
    ${long ? `<option value="lab" ${lab ? 'selected' : ''}>${escape(labTopic.title)}</option>` : ''}
  </select>`;
  const tabs = word
    ? button(icon('back') + ' Vocabulary', '#words', 'plain')
    : Object.entries(modes)
        .map(
          ([mode, label]) =>
            `<a href="${link(mode)}" ${(lab ? 'typing' : page) === mode ? 'aria-current="page"' : ''}>${label}</a>`,
        )
        .join('');
  main.innerHTML = `<div class="typeBar">
      <h1 class="visuallyHidden">Typing practice</h1>
      <div class="typeModes">${tabs}</div>
      <div class="typeStats">
        <span><b id="speed">0</b> WPM</span><span><b id="accuracy">100%</b> Accuracy</span>
        <button id="restart" title="Restart passage" aria-label="Restart passage">
          <svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="M3 4v6h6M3 10a9 9 0 1 1 1 7"/></svg>
        </button>
      </div>
    </div>
    <div class="typeTopic">${title}${page === 'type' ? '<small>10% of your session</small>' : ''}</div>
    <div class="practice">
      <label id="target" for="typing"></label>
      <textarea class="visuallyHidden" id="typing" aria-label="Type the passage" aria-describedby="target" rows="1" autocomplete="off" autocapitalize="off" autocorrect="off" spellcheck="false"></textarea>
    </div>
    <progress id="typed" aria-label="Passage progress" value="0" max="${Array.from(passage).length}"></progress>
    <div id="typeActions" role="status" hidden></div>
    <div class="guideBar">
      <span id="hint"></span>
      <label class="handSwitch">Hands <input type="checkbox" id="showHands" role="switch" checked></label>
    </div>
    <svg id="keyboard" viewBox="0 0 900 354" aria-hidden="true"></svg>`;
  if (!word) {
    $('#topic').onchange = (event) => {
      const topic = event.target.value;
      location.hash = topic === 'lab' ? 'lab-typing' : link(lab ? 'typing' : page, topic);
    };
  }
  $('#restart').onclick = () => typing(startTyping, page, word, labTopic);
  const actions = $('#typeActions');
  async function complete(seconds, mistakes) {
    actions.hidden = false;
    if (!word && !long) {
      actions.textContent = 'Saving…';
      try {
        await submit(page, passage, seconds, Math.min(10000, mistakes));
      } catch {
        if (!actions.isConnected) return;
        actions.innerHTML = 'Could not save your practice. <button class="btn soft">Retry</button>';
        actions.querySelector('button').onclick = () => complete(seconds, mistakes);
        return;
      }
    }
    if (!actions.isConnected) return;
    const next = word
      ? button('Vocabulary', '#words')
      : lab
        ? button('Open Labs', '/learning/labs')
        : long || sql
          ? button('Next passage ' + icon('arrow'), link(page, (day.id + 1) % summary.days.length))
          : follow();
    actions.innerHTML = `<strong>${icon('done')} Passage complete</strong>${next}<button class="btn soft" id="again">Type again</button>`;
    $('#again').onclick = $('#restart').onclick;
  }
  startTyping(main, passage, complete, toast);
}
function finish() {
  const id = day.id;
  return frame(
    day.percent === 100 ? 'Daily goal complete' : 'Your session',
    `<p>You completed ${day.percent}% of this session. ${id === 0 ? 'Your course progress is unchanged.' : 'Your week is ' + summary.percent + '% complete.'}</p>
    <p class="example">${escape(lesson.passage)}</p><p>Try explaining it again from memory tomorrow. For extra typing, <a href="#words">practise your approved vocabulary</a>.</p>
    <div class="actions">${button('Back to today', '#today', 'soft')}${button('Go further', link('extra'))}${id < 8 ? button('Next session ' + icon('arrow'), link('day', id + 1), 'plain') : button('Course', '#week', 'plain')}</div>`,
  );
}

function dataTable(name, columns, rows) {
  return `<div class="data"><table><caption>${escape(name)}</caption>
    <thead><tr>${columns.map((v) => '<th>' + escape(v) + '</th>').join('')}</tr></thead>
    <tbody>${rows.map((row) => '<tr>' + row.map((v) => '<td>' + escape(v) + '</td>').join('') + '</tr>').join('')}</tbody></table></div>`;
}

// This is a projection and equality filter on the displayed example, with no SQL execution.
function queryLab() {
  const { table, columns, rows } = lesson.exercise;
  const options = columns
    .map((name, i) => `<option value="${i}">${escape(name)}</option>`)
    .join('');
  return `<h2>Build a query</h2><p>Choose columns, then add a condition. Predict which rows will remain before revealing the result.</p>
    ${dataTable(table, columns, rows)}
    <form id="builder">
    <fieldset><legend>Columns to return</legend><div class="actions">${columns.map((name, i) => `<label class="tag"><input name="field" type="checkbox" value="${i}" ${i === 0 ? 'checked' : ''}> ${escape(name)}</label>`).join('')}</div></fieldset>
    <div class="row"><label>Filter by<select id="field"><option value="">All rows</option>${options}</select></label>
    <label id="filterValue" hidden>Equals<select id="value"></select></label></div>
    <pre id="query"></pre><div class="actions"><button class="btn primary">Show result</button>${quickNote()}</div>
    <div aria-live="polite" id="result"></div></form>`;
}
function bindBuilder() {
  const { table, columns, rows } = lesson.exercise;
  const form = $('#builder'),
    field = $('#field'),
    value = $('#value'),
    output = $('#result');
  const indices = () => new FormData(form).getAll('field').map(Number);
  const update = () => {
    output.replaceChildren();
    const selected = indices();
    const literal = /^\d+$/.test(value.value)
      ? value.value
      : "'" + value.value.replaceAll("'", "''") + "'";
    const condition = field.value ? ' WHERE ' + columns[field.value] + ' = ' + literal : '';
    $('#query').textContent = selected.length
      ? 'SELECT ' + selected.map((i) => columns[i]).join(', ') + ' FROM ' + table + condition + ';'
      : 'Choose at least one column.';
    form.querySelector('button').disabled = !selected.length;
  };
  field.onchange = () => {
    $('#filterValue').hidden = !field.value;
    value.replaceChildren();
    if (field.value)
      for (const text of new Set(rows.map((r) => r[field.value])))
        value.add(new Option(text, text));
  };
  form.onchange = update;
  form.onsubmit = (e) => {
    e.preventDefault();
    const selected = indices();
    const matches = rows.filter((row) => !field.value || row[field.value] === value.value);
    output.innerHTML = dataTable(
      matches.length + ' matching ' + (matches.length === 1 ? 'row' : 'rows'),
      selected.map((i) => columns[i]),
      matches.map((row) => selected.map((i) => row[i])),
    );
    output.scrollIntoView({ block: 'nearest' });
  };
  update();
}

function extra() {
  const reference =
    lesson.id === 1
      ? '<a target="_blank" rel="noopener noreferrer" href="https://javabrains.io/courses/relational-databases-and-sql">Java Brains · optional course preview</a>'
      : '';
  return frame(
    'Go further · 20 minutes',
    `<p class="question">${escape(lesson.extension)}</p>
    <p>Try the task on paper or in a note. Come back to your explanation after a break.</p>
    <div class="example"><strong>Further reading</strong><p><a target="_blank" rel="noopener noreferrer" href="${escape(lesson.url)}">${escape(lesson.source)}</a></p>${reference}</div>
    ${queryLab()}
    <h2>More time?</h2><p>Design a small report for a teammate. Invent five rows, write a query, predict its result and include one case that should be excluded. Save your progress in Notes.</p>
    <div class="actions">${button('Practise symbols', link('code'), 'soft')}</div>`,
  );
}

let noteList = [],
  vocabulary;
function noteTitle(lessonId, checkpoint) {
  if (checkpoint) return checkpoint === 'alert' ? 'Lab · Single alert' : 'Lab · Morning report';
  return summary.days[lessonId].title;
}

function openNote(note = null) {
  const checkpoint = note?.checkpoint ?? null;
  const lessonId = checkpoint ? null : (note?.lesson ?? lesson.id);
  const tag = '#next-week';
  modal.innerHTML = `<form id="noteForm"><div class="row"><h2 id="dialog-title">${note ? 'Edit note' : 'Quick note'}</h2><button class="btn plain" type="button" aria-label="Close" id="close">${icon('close')}</button></div>
    <p>${escape(noteTitle(lessonId, checkpoint))} · Obsidian</p>
    <label>Note<textarea required maxlength="4000" rows="6" placeholder="A question, new term or idea…"></textarea></label>
    <label class="tag"><input type="checkbox" id="tag"> Suggest for next week</label>
    <div id="conflict" role="alert"></div><div class="actions"><button class="btn primary">Save note</button><button type="button" id="copyNote" class="btn soft">Copy draft</button></div></form>`;
  const area = modal.querySelector('textarea');
  area.value = note?.text ?? '';
  $('#tag').checked = area.value.includes(tag);
  $('#close').onclick = () => modal.close();
  $('#copyNote').onclick = async () => {
    try {
      await navigator.clipboard.writeText(area.value);
      $('#copyNote').textContent = 'Copied';
    } catch {
      area.select();
      $('#copyNote').textContent = 'Press ⌘C';
    }
  };
  $('#noteForm').onsubmit = (e) => {
    e.preventDefault();
    guard(e.submitter, async () => {
      const text = area.value.replaceAll(tag, '').trim();
      if (!text) {
        area.focus();
        return;
      }
      try {
        const saved = await api('notes', {
          lesson: lessonId,
          checkpoint,
          id: note?.id,
          original: note?.text,
          text: text + ($('#tag').checked ? '\n\n' + tag : ''),
        });
        if (saved.conflict) {
          $('#conflict').innerHTML =
            `<p>Edited in Obsidian. Your draft is still above. Save it as a new note to keep both.</p><pre>${escape(saved.conflict.text)}</pre><button type="button" class="btn soft" id="newCopy">Keep both</button>`;
          $('#newCopy').onclick = () => {
            note = null;
            $('#noteForm').requestSubmit($('#noteForm .primary'));
          };
          return;
        }
        modal.close();
        toast('Saved to your Obsidian vault');
        if (currentPage === 'notes' || currentPage === 'week') await render();
      } catch {
        $('#conflict').textContent =
          'Could not save. Check the vault connection, then retry or copy your draft.';
      }
    });
  };
  modal.showModal();
  area.focus();
}
async function notes() {
  let warning = '';
  try {
    noteList = await api('notes');
  } catch {
    noteList = [];
    warning =
      'Could not open your vault. Check the configured Obsidian folder. You can still copy a draft or continue practising.';
  }
  return (
    heading('Notes', 'Markdown files shared with your Obsidian vault') +
    (noteList.length
      ? `<div class="noteGrid">${noteList.map((n, i) => `<button class="card note" data-edit="${i}"><span class="kicker">${escape(noteTitle(n.lesson, n.checkpoint))}</span><span>${escape(n.text)}</span><small>${date(n.modified)} · Edit note</small></button>`).join('')}</div>`
      : `<section class="card"><h2>${warning ? 'Vault unavailable' : 'Keep a thought'}</h2><p>${warning || 'Save a question during a lesson. Use #next-week to suggest a topic for the next course.'}</p>${quickNote()}</section>`)
  );
}
async function words() {
  vocabulary = await api('words');
  const pending = vocabulary.pending.slice(0, 50);
  return (
    heading(
      'Vocabulary',
      'Review corrections in batches. Only approved examples enter typing practice.',
    ) +
    `<div class="grid"><section class="card"><div class="row"><h2>For review</h2><strong>${vocabulary.pending.length}</strong></div>
    ${
      pending.length
        ? `<form id="review">${pending
            .map(
              (w, i) => `<div class="word">
      <input aria-label="Term ${i + 1}" maxlength="120" value="${escape(w.term)}">
      <small>${escape(w.reason)}</small>
      <textarea aria-label="Example ${i + 1}" maxlength="400" rows="2">${escape(w.example)}</textarea>
      <select aria-label="Decision ${i + 1}"><option value="">Decide later</option><option value="yes">Approve</option><option value="no">Dismiss</option></select>
      </div>`,
            )
            .join(
              '',
            )}<div class="actions"><button class="btn primary">Save decisions</button><button type="button" class="btn soft" id="approve">Select all for approval</button></div></form>`
        : '<p>' +
          (vocabulary.available
            ? 'You’re caught up.'
            : 'No protected language log found. Lessons and typing are still available.') +
          '</p>'
    }</section>
    <section class="card"><h2>Ready to type</h2>${vocabulary.approved.length ? vocabulary.approved.map((w, i) => `<button class="activity" data-word="${i}"><div><strong>${escape(w.term)}</strong><small>${escape(w.example)}</small></div>${icon('type')}</button>`).join('') : '<p>Approve a sentence to practise it here at your own pace.</p>'}</section></div>`
  );
}
function bindWords() {
  if (!$('#review')) return;
  $('#approve').onclick = () =>
    document.querySelectorAll('.word select').forEach((el) => {
      if (!el.value) el.value = 'yes';
    });
  $('#review').onsubmit = (e) => {
    e.preventDefault();
    const decisions = Array.from(document.querySelectorAll('.word')).flatMap((element, i) => {
      const choice = element.querySelector('select').value;
      return choice
        ? [
            {
              id: vocabulary.pending[i].id,
              approved: choice === 'yes',
              term: element.querySelector('input').value,
              example: element.querySelector('textarea').value,
            },
          ]
        : [];
    });
    if (!decisions.length) return toast('Select at least one decision.');
    guard(e.submitter, async () => {
      await api('words', decisions);
      await render();
      toast('Vocabulary updated');
    });
  };
}
async function guard(control, action) {
  if (control?.disabled) return;
  if (control) control.disabled = true;
  try {
    await action();
  } catch (e) {
    toast(e.message || 'Please retry.');
  } finally {
    if (control?.isConnected && !$('#feedback .success')) control.disabled = false;
  }
}

let generation = 0;
async function render() {
  const mine = ++generation;
  if (modal.open) modal.close();
  const draftRoute = location.hash.match(/^#(drafts|draft-practice)(?:\/([1-9]\d{0,14}))?$/);
  const sqlRoute = location.hash.match(/^#(sql-reviews|sql-review\/((?:reading|filtering)-v1-[1-6]))$/);
  const [, route, id] = sqlRoute || draftRoute || location.hash.match(
    /^#(today|day|study|exercise|check|review|typing|lab-typing|type|code|week|skills|java|extra|finish|notes|words|word)(?:\/([0-8]))?$/,
  ) || ['', 'today'];
  const page = sqlRoute && id ? 'sql-review' : route;
  currentPage = page;
  main.inert = true;
  try {
    const data = await api('session' + (id && !draftRoute && !sqlRoute ? '?lesson=' + id : ''));
    if (mine !== generation) return;
    setSession(data);
    const isTyping = ['typing', 'lab-typing', 'type', 'code', 'word'].includes(page);
    const section = draftRoute ? 'drafts' : sqlRoute ? 'skills' : isTyping
      ? 'typing'
      : ['week', 'skills', 'java', 'words', 'notes'].includes(page)
        ? page
        : 'today';
    document.querySelectorAll('nav a').forEach((a) => {
      if (a.hash === '#' + section) a.setAttribute('aria-current', 'page');
      else a.removeAttribute('aria-current');
    });
    document.title =
      { typing: 'Typing', week: 'Course', skills: 'Skills', java: 'Java', drafts: 'Drafts', words: 'Vocabulary', notes: 'Notes', today: 'Today' }[
        section
      ] + ' · Solo Master';
    const views = {
      today: async () => home(true, await api('java')),
      day: home,
      week,
      skills: () => skillMap(id),
      java: async () => javaActivity(await api('java')),
      'sql-reviews': sqlReviewSets,
      'sql-review': async () => sqlVariantView(await api('sql-review/' + id)),
      drafts: () => exerciseDrafts(id),
      'draft-practice': () => draftPractice(id),
      study,
      exercise: () => exercise('exercise'),
      check: () => exercise('check'),
      review: () => exercise('check'),
      extra,
      finish,
      notes,
      words,
    };
    if (page === 'word' && !selectedWord) {
      location.replace('#words');
      return;
    }
    const [trainer, labTopic] = isTyping
      ? await Promise.all([import('./typing.js'), import('./lab-typing.js')]) : [];
    const content = views[page] ? await views[page]() : '';
    if (mine !== generation) return;
    main.innerHTML = content;
    main.inert = false;
    main.dataset.view = page;
    main.focus({ preventScroll: true });
    if (trainer) typing(trainer.startTyping, page, page === 'word' ? selectedWord : null, labTopic.LAB_TYPING);
    if (page === 'study')
      $('#studied').onclick = (e) =>
        guard(e.currentTarget, async () => {
          await submit('study', 'done');
          if (currentPage === 'study') location.hash = link(nextStage());
        });
    if ($('#problem')) {
      const stage = page === 'review' ? 'check' : page;
      $('#problem').onsubmit = (e) => {
        e.preventDefault();
        guard(e.submitter, () => answer(stage, false));
      };
      $('#help').onclick = (e) => guard(e.currentTarget, () => answer(stage, true));
    }
    if (page === 'words') bindWords();
    if (page === 'java') bindJavaActivity();
    if (page === 'sql-review') bindSqlVariants(id);
    if (page === 'sql-reviews') {
      main.querySelectorAll('[data-approve-sql]').forEach((control) => {
        control.onclick = () => guard(control, async () => {
          await api('sql-review', { questionSet: control.dataset.approveSql });
          if (control.isConnected) await render();
        });
      });
    }
    if (page === 'extra') bindBuilder();
    if (page === 'drafts' && id) bindDraftReview(id);
    if (page === 'draft-practice') bindDraftPractice(id);
  } catch {
    if (mine !== generation) return;
    main.inert = false;
    main.innerHTML =
      '<section class="card"><h1>Unable to load practice</h1><p>Check that Solo Master is running locally, then try again.</p><button class="btn primary" id="reload">Retry</button></section>';
    $('#reload').onclick = render;
  }
  window.scrollTo(0, 0);
}
let selectedWord;
main.addEventListener('click', (e) => {
  const button = e.target.closest('button');
  if (!button) return;
  if (button.hasAttribute('data-note')) openNote();
  if (button.hasAttribute('data-edit')) openNote(noteList[button.dataset.edit]);
  if (button.hasAttribute('data-word')) {
    selectedWord = vocabulary.approved[button.dataset.word];
    location.hash = 'word';
  }
});
window.addEventListener('hashchange', render);
window.addEventListener('pageshow', (e) => {
  if (e.persisted) render();
});
render();

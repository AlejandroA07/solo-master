const FILES_URL = '/learning/api/labs/overnight-jobs/files';
const CHECK_URL = '/learning/api/labs/overnight-jobs/check/';
const HISTORY_URL = '/learning/api/labs/overnight-jobs/history/';
const RESUME_URL = '/learning/api/labs/overnight-jobs/resume';
const prepareButton = document.querySelector('#prepare-lab');
const statusMessage = document.querySelector('#labs-status');
const locations = document.querySelector('#lab-locations');
const command = document.querySelector('#lab-command');
const copyCommand = document.querySelector('#copy-lab-command');
const sqliteCommands = document.querySelector('#lab-sqlite');
const checkCommand = document.querySelector('#lab-check-command');
const checkpoints = document.querySelectorAll('input[name="checkpoint"]');
const checkButton = document.querySelector('#check-lab');
const checkResult = document.querySelector('#lab-check-result');
const checkStatus = document.querySelector('#lab-check-status');
const checkVersion = document.querySelector('#lab-check-version');
const checkScenarios = document.querySelector('#lab-check-scenarios');
const queryHint = document.querySelector('#lab-query-hint');
const historyPanel = document.querySelector('#lab-history');
const historyStatus = document.querySelector('#lab-history-status');
const historyAttempts = document.querySelector('#lab-history-attempts');
const olderChecks = document.querySelector('#older-lab-checks');
const handover = document.querySelector('#lab-handover');
const handoverText = document.querySelector('#handover-text');
const handoverStatus = document.querySelector('#handover-status');
const compareButton = document.querySelector('#show-handover');
const saveButton = document.querySelector('#save-handover');
const copyHandover = document.querySelector('#copy-handover');
const example = document.querySelector('#handover-example');
const handovers = { alert: { text: '' }, report: { text: '' } };
const checks = { alert: {}, report: {} };
const histories = { alert: { attempts: [] }, report: { attempts: [] } };
let resumeWrites = Promise.resolve();
let files;
let checkpoint;

function showStatus(message, error = false) {
  statusMessage.toggleAttribute('data-error', error);
  statusMessage.textContent = message;
}

function terminalCommand() {
  const folder = "'" + files.folder.replaceAll("'", "'\\''") + "'";
  return `cd ${folder} && sqlite3 -readonly jobs.db`;
}

function filePath(key) {
  if (key === 'command') return terminalCommand();
  if (key === 'check-command') return checkCommand.textContent;
  return files[key === 'solution' ? checkpoint : key];
}

function renderPaths() {
  locations.hidden = !files;
  copyCommand.hidden = !files;
  prepareButton.textContent = files ? 'Prepare missing files' : 'Get practice files';
  prepareButton.classList.toggle('primary', !files);
  prepareButton.classList.toggle('ghost', Boolean(files));
  if (files) {
    for (const field of locations.querySelectorAll('[data-path]')) {
      field.textContent = filePath(field.dataset.path);
    }
    command.textContent = terminalCommand();
  }
}

function renderHandover() {
  const draft = handovers[checkpoint];
  const text = draft.text.trim();
  const opened = Boolean(text && draft.comparing);
  compareButton.disabled = !text;
  compareButton.textContent = opened ? 'Hide example' : 'Compare with example';
  compareButton.setAttribute('aria-expanded', String(opened));
  saveButton.disabled = !text || draft.saving || text === draft.saved;
  copyHandover.disabled = !text;
  example.hidden = !opened;
  handoverStatus.textContent = draft.status ?? '';
}

function scenarioItem(scenario) {
  const item = document.createElement('li');
  const name = document.createElement('strong');
  name.textContent = scenario.name + (scenario.passed ? ' passed. ' : '. ');
  item.append(name, document.createTextNode(scenario.message));
  if (!scenario.passed) {
    const inspection = document.createElement('details');
    const summary = document.createElement('summary');
    summary.textContent = 'Inspect rows';
    const rows = document.createElement('pre');
    rows.textContent = 'Expected\n' + (scenario.expected.join('\n') || 'No rows')
      + '\n\nReturned\n' + (scenario.actual.join('\n') || 'No rows');
    inspection.append(summary, rows);
    item.append(inspection);
  }
  return item;
}

function renderCheck() {
  const state = checks[checkpoint];
  const result = state.result;
  checkButton.disabled = !files || Object.values(checks).some((entry) => entry.running);
  checkButton.textContent = state.running ? 'Checking…' : 'Check solution';
  checkResult.hidden = !state.running && !state.error && !result;
  checkStatus.textContent = state.running ? 'Checking the saved SQL…' : (state.error || result?.outcome.message || '');
  checkVersion.hidden = state.running || Boolean(state.error) || (!result?.checkedAt && !result?.completed);
  checkVersion.textContent = [
    result?.checkedAt ? `${result.filename} · Checked ${new Date(result.checkedAt).toLocaleString()}.` : '',
    result?.changed ? 'The file has changed since this check.' : '',
    result?.completed ? 'Checkpoint completed.' : '',
  ].filter(Boolean).join(' ');
  checkScenarios.replaceChildren(...(state.running || state.error ? [] : (result?.outcome.scenarios || []))
    .map(scenarioItem));
}

function historyItem(entry, state) {
  const item = document.createElement('li');
  const details = document.createElement('details');
  const heading = document.createElement('summary');
  const summary = document.createElement('p');
  const scenarios = document.createElement('ul');
  const label = entry.outcome.status === 'passed' ? 'Passed' : 'Needs work';
  const version = entry.matchesSavedQuery ? 'Matches saved SQL' : 'Different saved version';
  heading.textContent = `${new Date(entry.checkedAt).toLocaleString()} · ${label} · ${version}`;
  summary.textContent = entry.outcome.message;
  scenarios.append(...entry.outcome.scenarios.map(scenarioItem));
  details.append(heading, summary, scenarios);
  details.open = Boolean(state.openAttempts?.has(entry.id));
  details.addEventListener('toggle', () => {
    state.openAttempts ??= new Set();
    if (details.open) state.openAttempts.add(entry.id);
    else state.openAttempts.delete(entry.id);
  });
  item.append(details);
  return item;
}

function renderHistory() {
  const state = histories[checkpoint];
  historyStatus.textContent = state.loading ? 'Loading checks…'
    : state.error || (state.loaded && !state.attempts.length ? 'No completed checks yet.' : '');
  historyAttempts.replaceChildren(...state.attempts.map((entry) => historyItem(entry, state)));
  olderChecks.hidden = state.before == null;
  olderChecks.disabled = Boolean(state.loading);
}

async function loadHistory(key, older = false) {
  const state = histories[key];
  const revision = (state.revision || 0) + 1;
  state.revision = revision;
  state.loading = true;
  state.error = '';
  if (checkpoint === key) renderHistory();
  try {
    const url = HISTORY_URL + key + (older ? '?before=' + state.before : '');
    const response = await fetch(url);
    if (!response.ok) throw new Error('History unavailable');
    const { attempts, before } = await response.json();
    if (state.revision === revision) {
      state.attempts = older ? state.attempts.concat(attempts) : attempts;
      state.before = before;
      state.loaded = true;
    }
  } catch {
    if (state.revision === revision) state.error = 'Could not load check history. Try opening it again.';
  } finally {
    if (state.revision === revision) {
      state.loading = false;
      if (checkpoint === key) renderHistory();
    }
  }
}

async function loadCheck(key, run = false) {
  const state = checks[key];
  if (state.running || (!run && state.loaded)) return;
  const revision = (state.revision || 0) + 1;
  state.revision = revision;
  state.running = run;
  state.error = '';
  if (run) renderCheck();
  try {
    const response = await fetch(CHECK_URL + key,
      run ? { method: 'POST', headers: { 'X-Solo-Master': '1' }, body: '' } : {});
    if (!response.ok) throw new Error('Check unavailable');
    const result = response.status === 204 ? undefined : await response.json();
    if (state.revision === revision) {
      state.result = result;
      state.loaded = true;
      if (run && result?.checkedAt) {
        histories[key].loaded = false;
        if (checkpoint === key && historyPanel.open) loadHistory(key);
      }
    }
  } catch {
    if (state.revision === revision) state.error = 'Could not open the check result. Try again.';
  } finally {
    if (state.revision === revision) {
      state.running = false;
      if (run || checkpoint === key) renderCheck();
    }
  }
}

function selectCheckpoint() {
  checkpoint = location.hash === '#report' ? 'report' : 'alert';
  for (const choice of checkpoints) {
    choice.checked = choice.value === checkpoint;
  }
  for (const task of document.querySelectorAll('[data-task]')) {
    task.hidden = task.dataset.task !== checkpoint;
  }
  for (const name of document.querySelectorAll('[data-solution-name]')) {
    name.textContent = checkpoint + '.sql';
  }
  for (const sample of example.querySelectorAll('[data-example]')) {
    sample.hidden = sample.dataset.example !== checkpoint;
  }
  for (const hint of queryHint.querySelectorAll('[data-hint]')) {
    hint.hidden = hint.dataset.hint !== checkpoint;
  }
  queryHint.open = Boolean(checks[checkpoint].hintOpen);
  historyPanel.open = Boolean(histories[checkpoint].open);
  handoverText.value = handovers[checkpoint].text;
  renderHandover();
  renderCheck();
  renderHistory();
  loadCheck(checkpoint);
  if (historyPanel.open && !histories[checkpoint].loaded && !histories[checkpoint].loading) {
    loadHistory(checkpoint);
  }
  sqliteCommands.textContent = `.headers on\n.mode column\n.read explore.sql\n.read ${checkpoint}.sql`;
  checkCommand.textContent = `node scripts/check-lab.mjs ${checkpoint}`;
  renderPaths();
}

function rememberCheckpoint() {
  const key = checkpoint;
  resumeWrites = resumeWrites.then(() => fetch(RESUME_URL + '/' + key,
    { method: 'POST', headers: { 'X-Solo-Master': '1' }, body: '' })).catch(() => undefined);
}

function chooseCheckpoint() {
  selectCheckpoint();
  rememberCheckpoint();
}

async function restoreCheckpoint() {
  if (location.hash === '#alert' || location.hash === '#report') {
    rememberCheckpoint();
    return;
  }
  try {
    const response = await fetch(RESUME_URL);
    if (!response.ok || response.status === 204) return;
    const resume = await response.json();
    if (!location.hash && ['alert', 'report'].includes(resume.checkpoint)) {
      history.replaceState(null, '', '#' + resume.checkpoint);
      selectCheckpoint();
    }
  } catch {
    // The ticket can still open at Single alert when storage is unavailable.
  }
}

async function loadFiles(prepare = false) {
  prepareButton.disabled = true;
  if (prepare) showStatus('Preparing practice files…');
  try {
    const response = await fetch(
      FILES_URL,
      prepare ? { method: 'POST', headers: { 'X-Solo-Master': '1' }, body: '' } : {},
    );
    if (!response.ok) throw new Error('Lab storage is unavailable');
    files = response.status === 204 ? undefined : await response.json();
    showStatus(files ? 'Practice files are ready.' : '');
  } catch {
    files = undefined;
    showStatus('Practice files are unavailable. Check the lab folder and try again.', true);
  } finally {
    renderPaths();
    renderCheck();
    prepareButton.disabled = false;
  }
}

for (const choice of checkpoints) {
  choice.addEventListener('change', () => {
    history.replaceState(null, '', '#' + choice.value);
    chooseCheckpoint();
  });
}
window.addEventListener('hashchange', chooseCheckpoint);
prepareButton.addEventListener('click', () => loadFiles(true));
checkButton.addEventListener('click', () => loadCheck(checkpoint, true));
queryHint.addEventListener('toggle', () => {
  checks[checkpoint].hintOpen = queryHint.open;
});
historyPanel.addEventListener('toggle', () => {
  const state = histories[checkpoint];
  state.open = historyPanel.open;
  if (state.open && !state.loaded && !state.loading) loadHistory(checkpoint);
});
olderChecks.addEventListener('click', () => loadHistory(checkpoint, true));

window.addEventListener('focus', () => {
  if (checks[checkpoint].running) return;
  checks[checkpoint].loaded = false;
  loadCheck(checkpoint);
  if (historyPanel.open) loadHistory(checkpoint);
});

handoverText.addEventListener('input', () => {
  const draft = handovers[checkpoint];
  draft.text = handoverText.value;
  draft.status = '';
  renderHandover();
});

compareButton.addEventListener('click', () => {
  const draft = handovers[checkpoint];
  draft.comparing = !draft.comparing;
  renderHandover();
});

copyHandover.addEventListener('click', async () => {
  const draft = handovers[checkpoint];
  try {
    await navigator.clipboard.writeText(draft.text);
    draft.status = 'Draft copied.';
  } catch {
    if (handovers[checkpoint] === draft) handoverText.select();
    draft.status = 'Copy the selected text manually.';
  }
  renderHandover();
});

handover.addEventListener('submit', async (event) => {
  event.preventDefault();
  const draft = handovers[checkpoint];
  const text = draft.text.trim();
  if (!text || draft.saving || text === draft.saved) return;
  const body = { checkpoint, text, id: draft.id, original: draft.saved };
  draft.saving = true;
  draft.status = 'Saving handover…';
  renderHandover();
  try {
    const response = await fetch('/learning/api/notes', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Solo-Master': '1' },
      body: JSON.stringify(body),
    });
    if (response.status === 409) {
      draft.id = undefined;
      draft.status = 'Edited in Obsidian. Save again to keep both versions.';
    } else {
      if (!response.ok) throw new Error('Vault unavailable');
      draft.id = (await response.json()).id;
      draft.saved = text;
      draft.status = 'Saved to Notes and Obsidian.';
    }
  } catch {
    draft.status = 'Could not save. Check the vault and retry, or copy your draft.';
  } finally {
    draft.saving = false;
    renderHandover();
  }
});

for (const button of document.querySelectorAll('[data-copy]')) {
  button.addEventListener('click', async () => {
    try {
      await navigator.clipboard.writeText(filePath(button.dataset.copy));
      showStatus(button.dataset.copy.endsWith('command') ? 'Terminal command copied.' : 'Path copied.');
    } catch {
      showStatus('Select the text and copy it manually.', true);
    }
  });
}

selectCheckpoint();
restoreCheckpoint();
loadFiles();

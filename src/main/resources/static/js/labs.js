const FILES_URL = '/learning/api/labs/overnight-jobs/files';
const prepareButton = document.querySelector('#prepare-lab');
const statusMessage = document.querySelector('#labs-status');
const locations = document.querySelector('#lab-locations');
const command = document.querySelector('#lab-command');
const copyCommand = document.querySelector('#copy-lab-command');
const sqliteCommands = document.querySelector('#lab-sqlite');
const checkpoints = document.querySelectorAll('input[name="checkpoint"]');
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
  sqliteCommands.textContent = `.headers on\n.mode column\n.read explore.sql\n.read ${checkpoint}.sql`;
  renderPaths();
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
    prepareButton.disabled = false;
  }
}

for (const choice of checkpoints) {
  choice.addEventListener('change', () => {
    history.replaceState(null, '', '#' + choice.value);
    selectCheckpoint();
  });
}
window.addEventListener('hashchange', selectCheckpoint);
prepareButton.addEventListener('click', () => loadFiles(true));

for (const button of document.querySelectorAll('[data-copy]')) {
  button.addEventListener('click', async () => {
    try {
      await navigator.clipboard.writeText(filePath(button.dataset.copy));
      showStatus(button.dataset.copy === 'command' ? 'Terminal command copied.' : 'Path copied.');
    } catch {
      showStatus('Select the text and copy it manually.', true);
    }
  });
}

selectCheckpoint();
loadFiles();

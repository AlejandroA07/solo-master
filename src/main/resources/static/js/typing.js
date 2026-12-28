import { keyboard } from './keyboard.js';

export class TypingRun {
  constructor(passage) {
    this.letters = Array.from(passage);
    this.states = [];
    this.missed = new Set();
    this.strokes = 0;
    this.mistakes = 0;
    this.elapsed = 0;
    this.started = null;
  }

  get repairing() {
    return this.states.length === this.letters.length;
  }

  get cursor() {
    // At the end, revisit only the red letters. Never make the learner retype a correct suffix.
    return this.repairing ? this.states.indexOf('wrong') : this.states.length;
  }

  get count() {
    return this.states.filter((state) => state !== 'wrong').length;
  }

  get accuracy() {
    return this.strokes ? Math.round(100 * (1 - this.mistakes / this.strokes)) : 100;
  }

  seconds(now) {
    const ms = this.elapsed + (this.started === null ? 0 : now - this.started);
    return Math.max(1, Math.min(86400, Math.round(ms / 1000)));
  }

  wpm(now) {
    return Math.round((this.count * 12) / this.seconds(now));
  }

  pause(now) {
    if (this.started !== null) this.elapsed += now - this.started;
    this.started = null;
  }

  type(ch, now) {
    const i = this.cursor;
    if (i < 0) return;
    this.started ??= now;
    this.strokes++;
    if (ch !== this.letters[i]) {
      this.mistakes++;
      this.missed.add(i);
      this.states[i] = 'wrong';
    } else {
      this.states[i] = this.missed.has(i) ? 'fixed' : 'right';
    }
    if (this.cursor < 0) this.pause(now);
  }

  backspace() {
    if (!this.repairing) this.states.pop();
  }
}

let handsVisible = true;

export function startTyping(root, passage, complete, toast) {
  const get = (selector) => root.querySelector(selector);
  const input = get('#typing');
  const target = get('#target');
  const run = new TypingRun(passage);
  const guide = keyboard(get('#keyboard'));
  const switchHands = get('#showHands');
  const hint = get('#hint');
  const speed = get('#speed');
  let timer;
  let instruction;

  // Keep words together when the passage wraps. Learner examples are always plain text.
  const cells = [];
  for (const word of passage.match(/\S+\s*|\s+/g)) {
    const group = document.createElement('span');
    for (const ch of word) {
      const cell = document.createElement('span');
      cell.textContent = ch;
      group.append(cell);
      cells.push(cell);
    }
    target.append(group);
  }

  function tick() {
    if (!input.isConnected || run.started === null) clearInterval(timer);
    speed.textContent = run.wpm(performance.now());
  }

  function paint() {
    const index = run.cursor;
    for (const [i, cell] of cells.entries()) {
      const state = (run.states[i] || '') + (i === index ? ' cursor' : '');
      if (cell.className !== state) cell.className = state;
    }
    get('#accuracy').textContent = run.accuracy + '%';
    get('#typed').value = run.count;
    tick();
    const key = guide.show(run.letters[index]);
    if (index < 0) {
      hint.textContent = run.mistakes
        ? run.mistakes + (run.mistakes === 1 ? ' mistake' : ' mistakes') + ' corrected'
        : 'No mistakes';
      input.disabled = true;
      complete(run.seconds(performance.now()), run.mistakes);
      return;
    }
    instruction = (run.repairing ? 'Fix the red letters · ' : '') + key;
    hint.textContent = instruction;
    const active = cells[index];
    const y = active.offsetTop - target.scrollTop;
    if (y < -1 || y + active.offsetHeight > target.clientHeight + 1) {
      target.scrollTop = active.offsetTop - active.offsetHeight;
    }
  }

  function enter(data) {
    if (input.disabled || !data) return;
    for (const ch of data) run.type(ch, performance.now());
    if (!timer) timer = setInterval(tick, 500);
    paint();
  }

  input.onfocus = () => {
    hint.textContent = instruction;
  };
  input.onblur = () => {
    if (run.cursor >= 0) hint.textContent = 'Click the passage to resume';
    run.pause(performance.now());
    clearInterval(timer);
    timer = null;
  };
  input.onpaste = input.ondrop = (event) => {
    event.preventDefault();
    toast('Type the passage one character at a time.');
  };
  input.onbeforeinput = (event) => {
    if (event.inputType === 'deleteContentBackward') {
      event.preventDefault();
      run.backspace();
      paint();
    } else if (event.inputType === 'insertLineBreak') {
      event.preventDefault();
    }
  };
  input.oninput = (event) => {
    if (event.isComposing) return;
    // Leave a character for mobile keyboards to delete when Backspace is pressed.
    input.value = '\u200b';
    if (event.inputType === 'insertText') enter(event.data);
  };
  input.oncompositionend = (event) => {
    input.value = '\u200b';
    enter(event.data);
  };
  switchHands.checked = handsVisible;
  guide.hands(switchHands.checked);
  switchHands.onchange = () => {
    guide.hands(switchHands.checked);
    handsVisible = switchHands.checked;
    input.focus({ preventScroll: true });
  };
  paint();
  input.focus({ preventScroll: true });
}

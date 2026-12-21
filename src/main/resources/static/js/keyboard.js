// Swedish Pro on macOS. Keys are measured in units of 60 by 56.
// Fingers run from 0 (left little finger) to 9 (right little finger).
const keys = [];
const shortcuts = new Map();

function row(y, labels, fingers, x) {
  for (const [i, pair] of labels.entries()) {
    const [label, shifted] = pair;
    const key = { x, y, width: 1, label, shifted, finger: Number(fingers[i]) };
    keys.push(key);
    shortcuts.set(label, { key });
    shortcuts.set(shifted || label.toUpperCase(), { key, shift: true });
    x++;
  }
}

row(
  0,
  ['§°', '1!', '2"', '3#', '4€', '5%', '6&', '7/', '8(', '9)', '0=', '+?', '´`'],
  '0012336678999',
  0,
);
row(1, [...'qwertyuiopå', '¨^'], '012336678999', 1.5);
row(2, ['a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l', 'ö', 'ä', "'*"], '012336678999', 1.75);
row(3, ['<>', 'z', 'x', 'c', 'v', 'b', 'n', 'm', ',;', '.:', '-_'], '00123366789', 1.25);
for (const [symbol, label] of Object.entries({
  '@': '2',
  $: '4',
  '|': '7',
  '[': '8',
  ']': '9',
  '~': '¨',
  é: 'e',
  ü: 'u',
  '’': "'",
  '–': '-',
  '…': '.',
  '‘': 'n',
  '£': '3',
}))
  shortcuts.set(symbol, { key: shortcuts.get(label).key, option: true });
for (const [symbol, label] of Object.entries({
  '\\': '7',
  '{': '8',
  '}': '9',
  '—': '-',
  '”': '2',
  '“': 'n',
}))
  shortcuts.set(symbol, { key: shortcuts.get(label).key, option: true, shift: true });

function special(label, x, y, width, finger) {
  const key = { label, x, y, width, finger, special: true };
  keys.push(key);
  return key;
}
special('delete', 13, 0, 2, 9);
special('tab', 0, 1, 1.5, 0);
special('↵', 13.5, 1, 1.5, 9);
special('caps lock', 0, 2, 1.75, 0);

const shifts = [special('⇧ shift', 0, 3, 1.25, 0), special('shift ⇧', 12.25, 3, 2.75, 9)];
special('fn', 0, 4, 1, 0);
special('⌃', 1, 4, 1, 0);
// The ring finger can hold Option while the little finger holds Shift.
const options = [special('⌥', 2, 4, 1, 1), special('⌥', 11.25, 4, 1, 8)];
special('⌘', 3, 4, 1.25, 4);
special('⌘', 10, 4, 1.25, 5);
special('←', 12.25, 4, 0.9, 9);
special('↕', 13.15, 4, 0.95, 9);
special('→', 14.1, 4, 0.9, 9);
shortcuts.set(' ', { key: special('space', 4.25, 4, 5.75, 5) });

export function guideKeys(ch) {
  const match = shortcuts.get(ch);
  if (!match) return [];
  const opposite = match.key.finger < 5 ? 1 : 0;
  const result = [match.key];
  if (match.shift) result.push(shifts[opposite]);
  if (match.option) result.push(options[opposite]);
  return result;
}

const fingerNames = ['little finger', 'ring finger', 'middle finger', 'index finger', 'thumb'];

function instructions(ch, active) {
  if (!active.length) return ch ? 'Type ' + ch : '';
  const [key, ...modifiers] = active;
  const left = key.finger < 5;
  const finger = fingerNames[left ? key.finger : 9 - key.finger];
  const combo = [
    ...modifiers.map((k) => (k.label === '⌥' ? '⌥' : '⇧')),
    key.label.toUpperCase(),
  ].join(' + ');
  return combo + '  ·  ' + (left ? 'Left ' : 'Right ') + finger;
}

function element(parent, name, attributes, text = '') {
  const node = document.createElementNS('http://www.w3.org/2000/svg', name);
  for (const [attr, value] of Object.entries(attributes)) node.setAttribute(attr, value);
  node.textContent = text;
  parent.append(node);
  return node;
}

function centre(key) {
  // On wide keys the finger lands closer to the hand, inside the keycap.
  if (key === shifts[1]) return 773;
  if (key.label === 'space') return 447;
  return (key.x + key.width / 2) * 60;
}

function drawKey(svg, key) {
  const group = element(svg, 'g', {
    transform: 'translate(' + key.x * 60 + ' ' + key.y * 56 + ')',
    class: 'key',
  });
  if (key.label === '↵') {
    element(group, 'path', {
      class: 'return',
      d: 'M9 2H81Q88 2 88 9V103Q88 110 81 110H24Q17 110 17 103V61Q17 54 10 54H9Q2 54 2 47V9Q2 2 9 2Z',
    });
  } else {
    element(group, 'rect', { x: 2, y: 2, width: key.width * 60 - 4, height: 52, rx: 7 });
  }
  const x = key.width * 30;
  if (key.shifted) element(group, 'text', { x, y: 16, class: 'secondary' }, key.shifted);
  element(
    group,
    'text',
    { x, y: key.shifted ? 38 : 29, class: key.special ? 'special' : '' },
    key.label,
  );
  if (key.label === 'f' || key.label === 'j') element(group, 'path', { d: 'M23 45h14' });
  return group;
}

// Mirror the same hand about its little finger. Each finger curves from its knuckle
// to the actual key centre, with a small movement of the palm for longer reaches.
function hand(parent, left) {
  const side = left ? 1 : -1;
  const origin = left ? 135 : 675;
  const group = element(parent, 'g', {
    transform: 'translate(' + origin + ' 0) scale(' + side + ' 1)',
  });
  const outline = element(group, 'path', { class: 'palm' });
  const lit = element(group, 'path', { class: 'finger' });
  const nails = element(group, 'path', { class: 'nails' });
  let pose = rest();
  let frame;

  function rest() {
    return [
      [0, 153],
      [60, 137],
      [120, 134],
      [180, 144],
      [238, 251],
      [0, 0],
    ];
  }

  function draw(points, selected) {
    const [dx, dy] = points[5];
    let shape = `M${dx - 12} ${Math.max(364, dy + 360)} Q${dx - 25} ${dy + 285} ${dx - 24} ${dy + 239}`;
    let detail = '';
    let highlight = '';
    for (let i = 0; i < 4; i++) {
      const [x, y] = points[i];
      const base = dx + i * 55;
      const bottom = dy + (i === 0 ? 239 : 224);
      const r = i === 0 ? 20 : 23;
      // Turn the fingertip towards its target while keeping the knuckle on the palm.
      const distance = Math.hypot(x - base, y - bottom);
      const u = (x - base) / distance;
      const v = (y - bottom) / distance;
      const point = (side, along) => [x - v * side + u * along, y + u * side + v * along].join(' ');
      const segment = `Q${point(-r - 1, -30)} ${point(-r, 0)}
        C${point(-r, r * 1.35)} ${point(r, r * 1.35)} ${point(r, 0)}
        Q${point(r + 1, -30)} ${base + 25} ${dy + 224}`;
      if (i) shape += 'q3 10 5 0';
      if (selected.includes(i)) highlight += `M${base - (i ? 30 : 24)} ${bottom} ${segment}`;
      shape += segment;
      if (!selected.includes(i))
        detail += `M${point(-10, -5)} Q${point(-13, 15)} ${point(0, 15)}
        T${point(10, -5)} Q${point(0, -9)} ${point(-10, -5)}Z `;
      if (distance > 72) detail += `M${point(-10, -38)} Q${point(0, -35)} ${point(10, -38)} `;
    }
    const [tx, ty] = points[4];
    const thumb = `C${dx + 188} ${dy + 274} ${tx - 33} ${ty - 14} ${tx} ${ty - 19}
      C${tx + 26} ${ty - 22} ${tx + 28} ${ty + 1} ${tx + 16} ${ty + 21}
      Q${dx + 246} ${dy + 296} ${dx + 219} ${dy + 320}`;
    if (selected.includes(4)) highlight += `M${dx + 190} ${dy + 224} ${thumb}`;
    lit.setAttribute('d', highlight);
    outline.setAttribute(
      'd',
      shape + thumb + ` Q${dx + 192} ${dy + 342} ${dx + 194} ${Math.max(364, dy + 360)}Z`,
    );
    nails.setAttribute('d', detail);
  }

  return (active, animate) => {
    const to = rest();
    const targets = active.filter((key) => key.finger < 5 === left);
    const finger = (key) => (left ? key.finger : 9 - key.finger);
    const selected = targets.map(finger);
    if (targets.length) {
      const key = targets[0];
      const dx = (side * (centre(key) - origin) - to[selected[0]][0]) * 0.55;
      const dy = targets.some((k) => k.label === '⌥')
        ? 85
        : (key.y * 56 + 28 - to[selected[0]][1]) * 0.47;
      to[5] = [dx, dy];
      for (let i = 0; i < 5; i++) {
        to[i][0] += dx * (i === 4 ? 0.22 : 0.89);
        to[i][1] += dy * 0.62;
      }
      for (const target of targets) {
        to[finger(target)] = [side * (centre(target) - origin), target.y * 56 + 28];
      }
    }
    cancelAnimationFrame(frame);
    const from = pose;
    const start = performance.now();
    function move(now) {
      const t = animate ? Math.min(1, Math.max(0, (now - start) / 105)) : 1;
      pose = to.map((p, i) => p.map((v, j) => from[i][j] + (v - from[i][j]) * t));
      draw(pose, selected);
      if (t < 1) frame = requestAnimationFrame(move);
    }
    move(start);
  };
}

export function keyboard(svg) {
  const caps = new Map(keys.map((key) => [key, drawKey(svg, key)]));
  const hands = element(svg, 'g', { class: 'hands' });
  const left = hand(hands, true);
  const right = hand(hands, false);
  const reduced = matchMedia('(prefers-reduced-motion: reduce)');
  let last = [];
  return {
    hands(enabled) {
      hands.setAttribute('visibility', enabled ? 'visible' : 'hidden');
    },
    show(ch) {
      for (const key of last) caps.get(key).classList.remove('lit');
      const active = guideKeys(ch);
      for (const key of active) caps.get(key).classList.add('lit');
      const animate = last.length > 0 && !reduced.matches;
      left(active, animate);
      right(active, animate);
      last = active;
      return instructions(ch, active);
    },
  };
}

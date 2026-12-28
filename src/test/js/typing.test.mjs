import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { TypingRun } from '../../main/resources/static/js/typing.js';
import { guideKeys } from '../../main/resources/static/js/keyboard.js';
import { LAB_TYPING } from '../../main/resources/static/js/lab-typing.js';

test('a correction is yellow only at the missed position, even after multiple attempts', () => {
  const run = new TypingRun('jobs');
  run.type('j', 0);
  run.type('a', 100);
  assert.deepEqual(run.states, ['right', 'wrong']);
  run.backspace();
  run.backspace();
  run.type('j', 150);
  run.type('p', 200);
  run.backspace();
  run.type('o', 250);
  assert.deepEqual(run.states, ['right', 'fixed']);
  assert.equal(run.cursor, 2);
  assert.equal(run.mistakes, 2);
  assert.equal(run.accuracy, 60);
});

test('finishing with errors revisits missed letters and spaces without losing correct text', () => {
  const run = new TypingRun('a bcd');
  for (const ch of 'aXbcY') run.type(ch, 0);
  assert.equal(run.cursor, 1);
  assert.equal(run.count, 3);
  run.type(' ', 1000);
  assert.equal(run.cursor, 4);
  run.type('d', 2000);
  assert.equal(run.cursor, -1);
  assert.deepEqual(run.states, ['right', 'fixed', 'right', 'right', 'fixed']);
  assert.equal(run.count, 5);
  assert.equal(run.accuracy, 71);
});

test('speed counts five correct characters per word and excludes time away and after completion', () => {
  const run = new TypingRun('query');
  assert.equal(run.wpm(1000), 0);
  run.type('q', 1000);
  run.type('x', 2000);
  run.pause(2000);
  assert.equal(run.wpm(90000), 12);
  run.backspace();
  run.type('u', 90000);
  run.type('e', 91000);
  run.type('r', 92000);
  run.type('y', 93000);
  assert.equal(run.seconds(500000), 4);
  assert.equal(run.wpm(500000), 15);
});

test('Swedish Pro key and finger guides distinguish case, Shift, Option and Space', () => {
  const fingers = (ch) => guideKeys(ch).map((key) => key.finger);
  assert.deepEqual(fingers('b'), [3]);
  assert.deepEqual(fingers('u'), [6]);
  assert.deepEqual(fingers('U'), [6, 0]);
  assert.deepEqual(fingers('A'), [0, 9]);
  assert.deepEqual(fingers(' '), [5]);
  assert.deepEqual(
    guideKeys(';').map((key) => key.label),
    [',', '⇧ shift'],
  );
  assert.deepEqual(
    guideKeys('=').map((key) => key.label),
    ['0', '⇧ shift'],
  );
  assert.deepEqual(
    guideKeys('{').map((key) => key.label),
    ['8', '⇧ shift', '⌥'],
  );
  assert.deepEqual(guideKeys(undefined), []);
});

test('every prepared typing character has a key guide', () => {
  const course = JSON.parse(
    readFileSync(new URL('../../main/resources/learning/database.json', import.meta.url), 'utf8'),
  );
  for (const { passage, code, terms, example } of course.lessons) {
    for (const ch of new Set(
      [passage, code, example, ...Object.entries(terms).flat()].join(' - '),
    )) {
      assert.ok(guideKeys(ch).length, ch);
    }
  }
});

test('the lab handover passage has keyboard guidance and can be completed', () => {
  const run = new TypingRun(LAB_TYPING.passage);
  for (const [index, character] of Array.from(LAB_TYPING.passage).entries()) {
    assert.ok(guideKeys(character).length, character);
    run.type(character, index * 100);
  }
  assert.equal(run.cursor, -1);
  assert.equal(run.mistakes, 0);
});

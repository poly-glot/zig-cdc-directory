import assert from 'node:assert/strict';
import { test } from 'node:test';

import {
    NOTHING_SHOWN,
    failed,
    hiddenParts,
    progressOf,
    rebuilding,
    saved,
    saving,
    sentenceOf,
} from '../../main/resources/static/js/outcome.js';
import { UNMEASURED } from '../../main/resources/static/js/rules.js';

const measured = { ...UNMEASURED, inSync: true, memory: '3.1 MB', mysql: '2 links' };
const running = { indexUsable: false, progress: '40 of 100 links', proof: UNMEASURED, sentence: 'Rebuilding', state: 'running' };
const done = { indexUsable: true, progress: '2 of 2 links', proof: measured, sentence: '2 links rebuilt.', state: 'done' };
const outcome = { proof: UNMEASURED, sentence: '1 link updated.', spread: false };

const after = (state, ...steps) => steps.reduce((now, step) => ({ ...now, ...step(now) }), { ...NOTHING_SHOWN, ...state });

const shownParts = (state) => {
    const parts = Object.entries(hiddenParts(state)).filter(([, isHidden]) => !isHidden);

    return parts.map(([selector]) => selector);
};

test('a toolbar with nothing to report shows only the figures', () => {
    assert.deepEqual(shownParts({ ...NOTHING_SHOWN, isOpen: true }), ['.proof', '.toolbar']);
    assert.equal(sentenceOf(NOTHING_SHOWN), '');
});

test('saving hides the figures and claims nothing about sync', () => {
    const state = after({ isOpen: true, proof: measured }, saving);

    assert.deepEqual(shownParts(state), ['.toolbar', '.toolbar__outcome']);
    assert.equal(sentenceOf(state), 'Saving');
    assert.deepEqual(state.proof, { ...measured, inSync: null });
});

test('a saved change shows its times, its events and the way to the site', () => {
    const state = after({ isOpen: true }, saving, () => saved(outcome));

    assert.deepEqual(shownParts(state), ['.proof', '.proof__group--events', '.timeline', '.toolbar', '.toolbar__outcome', '.toolbar__see']);
    assert.equal(sentenceOf(state), '1 link updated.');
});

test('a change that reached many links shows the spread', () => {
    const state = after({}, () => saved({ ...outcome, spread: true }));

    assert.equal(hiddenParts(state)['.spread'], false);
});

test('a failed save shows the figures again, unconfirmed', () => {
    const state = after(
        { isOpen: true, proof: measured },
        () => saved(outcome),
        saving,
        () => failed('No.'),
    );

    assert.deepEqual(shownParts(state), ['.proof', '.toolbar', '.toolbar__outcome']);
    assert.deepEqual(state.proof, UNMEASURED);
    assert.equal(sentenceOf(state), 'No.');
});

test('a running rebuild shows its progress in place of the figures', () => {
    const state = after({ isOpen: true }, saving, () => rebuilding(running));

    assert.deepEqual(shownParts(state), ['.toolbar', '.toolbar__outcome', '.toolbar__progress', '.toolbar__rebuild']);
    assert.equal(sentenceOf(state), 'Rebuilding');
    assert.equal(progressOf(state), '40 of 100 links');
});

test('a finished rebuild says so and shows the figures', () => {
    const state = after({ isOpen: true, rebuild: done });

    assert.deepEqual(shownParts(state), ['.proof', '.toolbar', '.toolbar__outcome']);
    assert.equal(sentenceOf(state), '2 links rebuilt.');
});

test('a save during a rebuild keeps the progress beside its own sentence', () => {
    const state = after({ rebuild: running }, saving);

    assert.equal(sentenceOf(state), 'Saving');
    assert.equal(progressOf(state), '40 of 100 links');
    assert.equal(hiddenParts(state)['.toolbar__progress'], false);
});

test('a rebuild that ends after a save is reported beside the outcome', () => {
    const state = after(
        { rebuild: running },
        () => saved(outcome),
        () => ({ rebuild: done }),
    );

    assert.equal(sentenceOf(state), '1 link updated.');
    assert.equal(progressOf(state), '2 links rebuilt.');
    assert.equal(hiddenParts(state)['.toolbar__progress'], true);
    assert.equal(hiddenParts(state)['.toolbar__rebuild'], false);
});

test('the next save drops a rebuild that has ended', () => {
    assert.equal(after({ rebuild: done }, saving).rebuild, null);
});

test('a notice is added to what is on screen', () => {
    assert.equal(sentenceOf({ ...NOTHING_SHOWN, notice: 'Unread.' }), 'Unread.');
    assert.equal(sentenceOf({ ...NOTHING_SHOWN, message: 'Saved.', notice: 'Unread.' }), 'Saved. Unread.');
});

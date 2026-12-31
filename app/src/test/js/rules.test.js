import assert from 'node:assert/strict';
import { test } from 'node:test';

import { ACTIONS } from '../../main/resources/static/js/actions.js';
import { UNMEASURED, categoryAfter, deskAfter, payload, syncSentence, tabAfter } from '../../main/resources/static/js/rules.js';

const link = { filedIn: '18', id: '4', status: 'APPROVED' };

test('the sync sentence names the other store when there is one', () => {
    assert.equal(syncSentence(true, 'MySQL'), 'In sync with MySQL');
    assert.equal(syncSentence(false, 'MySQL'), 'Not in sync with MySQL');
    assert.equal(syncSentence(true, undefined), 'In sync');
});

test('an unknown sync state is a dash, not a claim', () => {
    assert.equal(syncSentence(null, 'MySQL'), 'Sync with MySQL: –');
    assert.equal(syncSentence(null, undefined), 'Sync: –');
});

test('every unmeasured figure is a dash', () => {
    const { checksums, inSync, ...figures } = UNMEASURED;

    assert.equal(checksums, 'Checksums –');
    assert.equal(inSync, null);
    assert.deepEqual(figures, { behind: '–', binary: '–', elasticsearch: '–', memory: '–', mysql: '–' });
});

test('an edit leaves out a status that was not changed', () => {
    const sent = payload(ACTIONS.editLink, { link }, { status: 'APPROVED', title: 'New' });

    assert.deepEqual(sent, { openedIn: '18', title: 'New' });
});

test('an edit sends a status that was changed', () => {
    const sent = payload(ACTIONS.editLink, { link }, { status: 'REJECTED', title: 'New' });

    assert.deepEqual(sent, { openedIn: '18', status: 'REJECTED', title: 'New' });
});

test('a new link always sends its status', () => {
    const sent = payload(ACTIONS.addLink, { category: '18', link: null }, { status: 'PENDING', title: 'New' });

    assert.deepEqual(sent, { status: 'PENDING', title: 'New' });
});

test('a bulk action sends the selected links with the answers', () => {
    const sent = payload(ACTIONS.moveLinks, { link: null, links: ['4', '5'] }, { categoryId: '7' });

    assert.deepEqual(sent, { categoryId: '7', links: ['4', '5'] });
});

test('an action on one thing does not send the selection', () => {
    assert.deepEqual(payload(ACTIONS.rename, { link: null, links: ['4'] }, { name: 'Art' }), { name: 'Art' });
    assert.deepEqual(payload(ACTIONS.deleteLink, { link, links: ['5'] }, {}), {});
});

test('a change to links keeps the open category', () => {
    assert.equal(categoryAfter(ACTIONS.editLink, { category: '18', link }, { select: 7 }), '18');
    assert.equal(categoryAfter(ACTIONS.moveLinks, { category: '18', link: null }, { select: 7 }), '18');
});

test('a change to a link found by search opens the category it is in', () => {
    assert.equal(categoryAfter(ACTIONS.editLink, { link }, { select: 7 }), 7);
});

test('a change to a category opens the category the server names', () => {
    assert.equal(categoryAfter(ACTIONS.deleteCategory, { category: '18', link: null }, { select: 2 }), 2);
    assert.equal(categoryAfter(ACTIONS.deleteCategory, { category: '18', link: null }, { select: null }), null);
});

test('the desk stays on its page only in the same category', () => {
    const current = { category: '18', listed: '3' };

    assert.equal(deskAfter(18, current), '/admin/desk/18?page=3');
    assert.equal(deskAfter(null, current), '/admin/desk/18?page=3');
    assert.equal(deskAfter(7, current), '/admin/desk/7?page=1');
});

test('the arrow keys go round the tabs', () => {
    assert.equal(tabAfter('ArrowRight', 0, 3), 1);
    assert.equal(tabAfter('ArrowRight', 2, 3), 0);
    assert.equal(tabAfter('ArrowLeft', 1, 3), 0);
    assert.equal(tabAfter('ArrowLeft', 0, 3), 2);
});

test('Home and End go to the first and last tab', () => {
    assert.equal(tabAfter('Home', 2, 3), 0);
    assert.equal(tabAfter('End', 0, 3), 2);
});

test('any other key leaves the tabs alone', () => {
    assert.equal(tabAfter('Enter', 0, 3), null);
});

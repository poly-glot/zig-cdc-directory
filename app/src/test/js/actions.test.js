import assert from 'node:assert/strict';
import { test } from 'node:test';

import { ACTIONS } from '../../main/resources/static/js/actions.js';

const current = {
    category: '18',
    count: '1,204',
    link: { filedIn: '18', id: '4', title: 'Divots' },
    links: ['4', '5'],
    name: 'Animation',
    path: 'Arts › Animation',
    pending: '2',
    total: '31',
};

const noteOf = (name, changes) => ACTIONS[name].note({ ...current, ...changes });

test('each action posts to its own address', () => {
    const addresses = Object.fromEntries(Object.entries(ACTIONS).map(([name, { url }]) => [name, url(current)]));

    assert.deepEqual(addresses, {
        addCategory: '/admin/categories/18/children',
        addLink: '/admin/categories/18/links',
        approve: '/admin/categories/18/approve',
        approveLinks: '/admin/links/approve',
        deleteCategory: '/admin/categories/18/delete',
        deleteLink: '/admin/links/4/delete',
        deleteLinks: '/admin/links/delete',
        editLink: '/admin/links/4',
        move: '/admin/categories/18/move',
        moveLinks: '/admin/links/move',
        rebuild: '/admin/rebuild',
        rejectLinks: '/admin/links/reject',
        rename: '/admin/categories/18/rename',
    });
});

test('only approving and rejecting links ask nothing first', () => {
    const silent = Object.keys(ACTIONS).filter((name) => !ACTIONS[name].title);

    assert.deepEqual(silent, ['approveLinks', 'rejectLinks']);
});

test('every deletion is marked as dangerous and says it cannot be undone', () => {
    const deletions = Object.keys(ACTIONS).filter((name) => name.startsWith('delete'));
    const dangerous = Object.keys(ACTIONS).filter((name) => ACTIONS[name].danger);

    assert.deepEqual(dangerous, deletions);

    for (const name of deletions) {
        assert.match(noteOf(name), /This cannot be undone\.$/);
    }
});

test('a note counts one link without a plural', () => {
    assert.match(noteOf('rename', { count: '1' }), /^1 link under/);
    assert.match(noteOf('deleteCategory', { total: '1' }), /its 1 link\?/);
    assert.match(noteOf('approve', { pending: '1' }), /^Approve 1 pending link filed/);
    assert.match(noteOf('deleteLinks', { links: ['4'] }), /^Delete 1 link\?/);
    assert.match(noteOf('moveLinks', { links: ['4'] }), /^Move 1 link to/);
});

test('a note counts none or many links with a plural', () => {
    assert.match(noteOf('rename'), /^1,204 links under/);
    assert.match(noteOf('deleteCategory', { total: '0' }), /its 0 links\?/);
    assert.match(noteOf('approve'), /^Approve 2 pending links filed/);
    assert.match(noteOf('deleteLinks'), /^Delete 2 links\?/);
    assert.match(noteOf('moveLinks'), /^Move 2 links to/);
});

test('moving a category and rebuilding say what they reach', () => {
    assert.match(noteOf('move'), /every category and link under it/i);
    assert.match(noteOf('rebuild'), /MySQL is not touched/);
});

test('a category that moves is left out of its own new parents', () => {
    assert.equal(ACTIONS.move.moving(current), '18');
});

test('a form opens with what is stored', () => {
    assert.deepEqual(ACTIONS.rename.prefill(current), { name: 'Animation' });
    assert.deepEqual(ACTIONS.addLink.prefill(current), { path: 'Arts › Animation' });
    assert.deepEqual(ACTIONS.editLink.prefill(current), current.link);
});

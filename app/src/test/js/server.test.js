import assert from 'node:assert/strict';
import { test } from 'node:test';

import { latest, postJson, readHtml, readJson } from '../../main/resources/static/js/server.js';

const answerWith = (context, body, status = 200) =>
    context.mock.method(globalThis, 'fetch', () => Promise.resolve(new Response(body, { status })));

test('an answer is passed on', async (context) => {
    answerWith(context, '{"inSync":true}');

    assert.deepEqual(await readJson('/proof'), { body: { inSync: true }, failure: null, status: 200 });
});

test('an empty fragment is an answer, not a failure', async (context) => {
    answerWith(context, '');

    assert.deepEqual(await readHtml('/admin/tree'), { body: '', failure: null, status: 200 });
});

test('a refused connection is a failure without a status', async (context) => {
    context.mock.method(globalThis, 'fetch', () => Promise.reject(new TypeError('Failed to fetch')));

    assert.deepEqual(await readJson('/proof'), { body: null, failure: 'The server did not answer.', status: 0 });
});

test('a refusal keeps the message and the status of the server', async (context) => {
    answerWith(context, '{"message":"That name is taken."}', 409);

    assert.deepEqual(await postJson('/admin/links/4', {}), { body: null, failure: 'That name is taken.', status: 409 });
});

test('an error page is a plain message with the status', async (context) => {
    answerWith(context, '<h1>Error</h1>', 500);

    const expected = { body: null, failure: 'The server answered 500.', status: 500 };

    assert.deepEqual(await postJson('/admin/links/4', {}), expected);
    assert.deepEqual(await readHtml('/admin/desk/18'), expected);
});

test('a successful answer that is not JSON is a failure', async (context) => {
    answerWith(context, '<h1>Hello</h1>');

    assert.deepEqual(await readJson('/proof'), { body: null, failure: 'The answer of the server could not be read.', status: 200 });
});

test('values are posted as JSON', async (context) => {
    const { mock } = answerWith(context, '{}');

    await postJson('/admin/links/approve', { links: ['4', '5'] });

    assert.deepEqual(mock.calls[0].arguments, [
        '/admin/links/approve',
        { body: '{"links":["4","5"]}', headers: { 'Content-Type': 'application/json' }, method: 'POST' },
    ]);
});

test('only the answer to the latest question counts', async () => {
    const pending = [];
    const ask = latest((url) => new Promise((resolve) => pending.push(() => resolve(url))));
    const answers = [ask('/first'), ask('/second')];

    pending.reverse().forEach((answer) => answer());

    assert.deepEqual(await Promise.all(answers), [null, '/second']);
});

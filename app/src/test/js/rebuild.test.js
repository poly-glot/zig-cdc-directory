import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { setImmediate as settle } from 'node:timers/promises';

import { followRebuild } from '../../main/resources/static/js/rebuild.js';

const running = { indexUsable: false, state: 'running' };
const failedYetUnusable = { indexUsable: false, state: 'failed' };
const done = { indexUsable: true, state: 'done' };

beforeEach((context) => {
    context.mock.timers.enable({ apis: ['setTimeout'] });
});

function answerWith(context, ...answers) {
    return context.mock.method(globalThis, 'fetch', () => {
        const answer = answers.shift();

        return answer ? Promise.resolve(Response.json(answer)) : Promise.reject(new TypeError('Failed to fetch'));
    });
}

async function pass(context, seconds) {
    for (let second = 0; second < seconds; second++) {
        context.mock.timers.tick(1000);
        await settle();
        await settle();
    }
}

test('a rebuild is asked after every second until the index can be used', async (context) => {
    const shown = [];
    const asked = answerWith(context, running, failedYetUnusable, done, running);

    followRebuild(running, (status) => shown.push(status));
    await pass(context, 6);

    assert.deepEqual(shown, [running, failedYetUnusable, done]);
    assert.equal(asked.mock.callCount(), 3);
});

test('an answer that does not come is asked for again', async (context) => {
    const shown = [];
    answerWith(context, null, done);

    followRebuild(running, (status) => shown.push(status));
    await pass(context, 3);

    assert.deepEqual(shown, [done]);
});

test('an index that can be used already is not asked after', async (context) => {
    const asked = answerWith(context, running);

    followRebuild(done, assert.fail);
    await pass(context, 2);

    assert.equal(asked.mock.callCount(), 0);
});

test('a second rebuild takes over from the first', async (context) => {
    const second = [];
    answerWith(context, running, done);

    followRebuild(failedYetUnusable, assert.fail);
    followRebuild(running, (status) => second.push(status));
    await pass(context, 3);

    assert.deepEqual(second, [done]);
});

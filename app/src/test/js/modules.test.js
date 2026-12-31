import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { test } from 'node:test';

const SCRIPTS = new URL('../../main/resources/static/js/', import.meta.url);
const PAGE = /\b((document|history|location|window)\.\w|document,|new ResizeObserver|HTML\w*Element)/;
const IMPORT = /(?:from|import) '\.\/([\w-]+\.js)'/g;

const sources = new Map(
    readdirSync(SCRIPTS)
        .filter((name) => name.endsWith('.js'))
        .map((name) => [name, readFileSync(new URL(name, SCRIPTS), 'utf8')]),
);

function needsPage(name) {
    const source = sources.get(name);
    const imported = [...source.matchAll(IMPORT)].map(([, found]) => found);

    return PAGE.test(source) || imported.some(needsPage);
}

test('every script that works without a page has unit tests', () => {
    const testable = [...sources.keys()].filter((name) => !needsPage(name));
    const tested = readdirSync(new URL('.', import.meta.url))
        .filter((name) => name.endsWith('.test.js') && name !== 'modules.test.js')
        .map((name) => name.replace('.test.js', '.js'));

    assert.deepEqual(tested.sort(), testable.sort());
});

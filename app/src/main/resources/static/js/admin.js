import { ACTIONS } from './actions.js';
import { focusDesk, latestCategory, selectedLinks, showDesk, shownCategory } from './desk.js';
import { ask, readValues } from './dialog.js';
import { closest, field, part } from './dom.js';
import { categoryAfter, deskAfter, payload } from './rules.js';
import { postJson, readJson } from './server.js';
import { openToolbar, showChange, showFailure, showNotice, showRebuild, showSaving } from './toolbar.js';
import { openTree, showTree } from './tree.js';

const CONFLICT = 409;

const find = field(document, '#find');

const busy = new Set();

function showCategory(category) {
    openTree(category);
    showDesk(`/admin/desk/${category}`);
}

function showFound() {
    const query = encodeURIComponent(find.value.trim());

    showNotice(null);

    if (query === '') {
        showCategory(latestCategory());
        return;
    }

    showTree(`/admin/find/categories?q=${query}`);
    showDesk(`/admin/find/links?q=${query}`);
}

function showAgain(current) {
    if (find.value.trim() === '') {
        showDesk(deskAfter(null, current));
        return;
    }

    showFound();
}

function context(row) {
    const link = row && { ...row.dataset, id: row.dataset.link };

    return { ...shownCategory(), link, links: selectedLinks() };
}

async function answers(action, current) {
    if (!action.title) {
        return {};
    }

    return (await ask(action, current)) ? readValues() : null;
}

function showSaved(action, current, result) {
    const next = categoryAfter(action, current, result);

    find.value = '';
    showChange(result);
    openTree(next);
    showDesk(deskAfter(next, current), current.link);
}

async function save(action, current, values) {
    showNotice(null);
    showSaving();

    const { body, failure, status } = await postJson(action.url(current), payload(action, current, values));

    if (failure) {
        showFailure(failure);
    }

    if (status === CONFLICT) {
        showAgain(current);
    }

    return body;
}

async function perform(trigger) {
    const action = ACTIONS[trigger.dataset.action];
    const current = context(trigger.closest('tr'));
    const values = await answers(action, current);

    if (!values) {
        return;
    }

    openToolbar(trigger);

    const result = await save(action, current, values);

    if (!result) {
        return;
    }

    if (action.rebuild) {
        showRebuild(result);
        return;
    }

    showSaved(action, current, result);
}

async function run(trigger) {
    if (busy.has(trigger)) {
        return;
    }

    busy.add(trigger);

    try {
        await perform(trigger);
    } finally {
        busy.delete(trigger);
    }
}

async function resumeRebuild() {
    const { body } = await readJson('/admin/rebuild');

    if (body?.state === 'running') {
        openToolbar(part(document, '[data-action="rebuild"]'));
        showRebuild(body);
    }
}

document.addEventListener('click', (event) => {
    const trigger = closest(event, '[data-action]');

    if (trigger) {
        run(trigger);
    }
});

part(document, '.desk').addEventListener('click', (event) => {
    const link = closest(event, 'a[href^="/admin?category="]');
    const isNewTab = event.metaKey || event.ctrlKey || event.shiftKey;

    if (!(link instanceof HTMLAnchorElement) || isNewTab) {
        return;
    }

    event.preventDefault();
    find.value = '';
    showNotice(null);
    showCategory(new URL(link.href).searchParams.get('category'));
    focusDesk();
});

find.addEventListener('input', showFound);

resumeRebuild();

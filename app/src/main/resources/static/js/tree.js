import { showDesk } from './desk.js';
import { closest, markup, part, parts } from './dom.js';
import { latest, readHtml } from './server.js';
import { showNotice } from './toolbar.js';

const tree = part(document, '.tree');

const readTree = latest(readHtml);

const showUnread = (failure) => showNotice(`The categories could not be read. ${failure}`);

export async function showTree(url) {
    const answer = await readTree(url);

    if (!answer) {
        return;
    }

    if (answer.failure) {
        showUnread(answer.failure);
        return;
    }

    tree.replaceChildren(markup(answer.body));
    tree.querySelector('[aria-current]')?.scrollIntoView({ block: 'nearest' });
}

export const openTree = (category) => showTree(category ? `/admin/tree?open=${category}` : '/admin/tree');

function markCurrent(button) {
    tree.querySelector('[aria-current]')?.removeAttribute('aria-current');
    button?.setAttribute('aria-current', 'true');
}

async function openBranch(button) {
    const { body, failure } = await readHtml(`/admin/tree/${button.dataset.category}`);

    if (failure) {
        button.setAttribute('aria-expanded', 'false');
        showUnread(failure);
        return;
    }

    if (!button.nextElementSibling) {
        button.after(markup(body));
    }
}

function toggle(button) {
    if (!button.hasAttribute('aria-expanded')) {
        return;
    }

    const isExpanded = button.getAttribute('aria-expanded') === 'true';
    const isSelected = button.hasAttribute('aria-current');

    if (isExpanded && !isSelected) {
        return;
    }

    button.setAttribute('aria-expanded', String(!isExpanded));

    if (!isExpanded && !button.nextElementSibling) {
        openBranch(button);
    }
}

tree.addEventListener('click', async (event) => {
    const button = closest(event, '.tree__link');

    if (!button) {
        return;
    }

    const [previous] = parts(tree, '[aria-current]');

    showNotice(null);
    toggle(button);
    markCurrent(button);

    const isShown = await showDesk(`/admin/desk/${button.dataset.category}`);

    if (!isShown) {
        markCurrent(previous);
    }
});

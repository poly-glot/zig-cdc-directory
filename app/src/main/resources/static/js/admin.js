import { ACTIONS } from './actions.js';
import { ask, readValues } from './dialog.js';
import { announce, showChange, showRebuild, showSaving, stopRebuild } from './outcome.js';
import { openToolbar, refreshProof } from './shell.js';

const CONFLICT = 409;

const tree = document.querySelector('.tree');
const desk = document.querySelector('.desk');
const find = document.querySelector('#find');
const parentFind = document.querySelector('#parent-find');
const parentChoices = document.querySelector('#parent-choices');

const headline = () => desk.querySelector('.headline');
const pageBox = () => desk.querySelector('thead .tick__box');
const linkBoxes = () => [...desk.querySelectorAll('tbody .tick__box')];
const selectedLinks = () =>
    linkBoxes()
        .filter((box) => box.checked)
        .map((box) => box.closest('tr').dataset.link);

let lastCategory = headline()?.dataset.category;
let moving = '';

async function fragment(url) {
    const response = await fetch(url);

    return response.ok ? response.text() : '';
}

function latest() {
    let ticket = 0;

    return async (url, render) => {
        const mine = ++ticket;
        const html = await fragment(url);

        if (mine === ticket) {
            render(html);
        }
    };
}

const headSize = new ResizeObserver(([entry]) => {
    desk.style.setProperty('--head-size', `${entry.borderBoxSize[0].blockSize}px`);
});

function showTab() {
    const chosen = location.hash === '#category' ? 'category' : 'links';

    for (const tab of desk.querySelectorAll('[role="tab"]')) {
        const isChosen = tab.dataset.tab === chosen;

        tab.setAttribute('aria-selected', String(isChosen));
        tab.tabIndex = isChosen ? 0 : -1;
        desk.querySelector(`#${tab.getAttribute('aria-controls')}`).hidden = !isChosen;
    }
}

function chooseTab(tab) {
    const address = tab.dataset.tab === 'category' ? '#category' : location.pathname + location.search;

    history.replaceState(null, '', address);
    showTab();
    desk.scrollTop = 0;
}

function showSelection() {
    const count = selectedLinks().length;
    const isWholePage = count === linkBoxes().length;

    pageBox().checked = isWholePage;
    pageBox().indeterminate = count > 0 && !isWholePage;
    desk.querySelector('.selection').hidden = count === 0;
    desk.querySelector('.selection__count').textContent = `${count} selected`;
    desk.querySelector('[data-action="approve"]')?.toggleAttribute('hidden', count > 0);
}

function selectPage(isSelected) {
    for (const box of linkBoxes()) {
        box.checked = isSelected;
    }

    showSelection();
}

function settleDesk() {
    const head = desk.querySelector('.desk__head');

    showTab();
    headSize.disconnect();

    if (head) {
        headSize.observe(head);
    }
}

const fillTree = latest();
const fillDesk = latest();
const fillParents = latest();

const reveal = (element) => element?.scrollIntoView({ block: 'nearest' });

const showTree = (url) =>
    fillTree(url, (html) => {
        tree.innerHTML = html;
        reveal(tree.querySelector('[aria-current]'));
    });

const showDesk = (url, link) =>
    fillDesk(url, (html) => {
        desk.innerHTML = html;
        settleDesk();
        desk.scrollTop = 0;
        lastCategory = headline()?.dataset.category ?? lastCategory;
        reveal(link && desk.querySelector(`[data-link="${link.id}"]`));
    });

function deskAfter(select, { category, listed }) {
    const next = select ?? category;
    const page = String(next) === category ? listed : 1;

    return `/admin/desk/${next}?page=${page}`;
}

const openTree = (category) => showTree(category ? `/admin/tree?open=${category}` : '/admin/tree');

function markCurrent(button) {
    tree.querySelector('[aria-current]')?.removeAttribute('aria-current');
    button.setAttribute('aria-current', 'true');
}

async function toggle(button) {
    if (!button.hasAttribute('aria-expanded')) {
        return;
    }

    const isExpanded = button.getAttribute('aria-expanded') === 'true';
    const isSelected = button.hasAttribute('aria-current');

    if (isExpanded && !isSelected) {
        return;
    }

    button.setAttribute('aria-expanded', String(!isExpanded));

    if (isExpanded || button.nextElementSibling) {
        return;
    }

    const html = await fragment(`/admin/tree/${button.dataset.category}`);

    if (!button.nextElementSibling) {
        button.insertAdjacentHTML('afterend', html);
    }
}

function context(row) {
    const link = row && { ...row.dataset, id: row.dataset.link };

    return { ...headline()?.dataset, link, links: selectedLinks() };
}

async function post(url, values) {
    const response = await fetch(url, {
        body: JSON.stringify(values),
        headers: { 'Content-Type': 'application/json' },
        method: 'POST',
    });
    const body = await response.json();

    if (!response.ok) {
        throw new Error(body.message ?? `The server answered ${response.status}.`, { cause: response.status });
    }

    return body;
}

function showFailure(message) {
    showSaving();
    announce(message);
    refreshProof();
}

async function answers(action, current) {
    if (!action.title) {
        return {};
    }

    return (await ask(action, current)) ? readValues() : null;
}

function showFound() {
    const query = find.value.trim();

    if (query === '') {
        openTree(lastCategory);
        return showDesk(`/admin/desk/${lastCategory}`);
    }

    const encoded = encodeURIComponent(query);

    showTree(`/admin/find/categories?q=${encoded}`);
    return showDesk(`/admin/find/links?q=${encoded}`);
}

async function showAgain(current) {
    const isFinding = find.value.trim() !== '';

    await (isFinding ? showFound() : showDesk(deskAfter(null, current)));
}

async function run(trigger) {
    const action = ACTIONS[trigger.dataset.action];
    const current = context(trigger.closest('tr'));

    parentChoices.replaceChildren();
    moving = trigger.dataset.action === 'move' ? current.category : '';

    const values = await answers(action, current);

    if (!values) {
        return;
    }

    if (action.bulk) {
        values.links = current.links;
    }

    Object.assign(values, action.adds?.(current));

    if (values.status === current.link?.status) {
        delete values.status;
    }

    stopRebuild();
    openToolbar(trigger);
    showSaving();

    try {
        const result = await post(action.url(current), values);

        if (action.rebuild) {
            showRebuild(result);
            return;
        }

        showChange(result);
        find.value = '';

        const isLinkChange = action.bulk || current.link;
        const next = (isLinkChange && current.category) ?? result.select;
        await openTree(next);
        await showDesk(deskAfter(next, current), current.link);
    } catch (error) {
        showFailure(error.message);

        if (error.cause === CONFLICT) {
            await showAgain(current);
        }
    }
}

async function resumeRebuild() {
    const response = await fetch('/admin/rebuild');
    const status = response.ok && (await response.json());

    if (status && status.state === 'running') {
        openToolbar(document.querySelector('[data-action="rebuild"]'));
        showRebuild(status);
    }
}

document.addEventListener('click', (event) => {
    const trigger = event.target.closest('[data-action]');

    if (trigger) {
        run(trigger);
    }
});

tree.addEventListener('click', (event) => {
    const button = event.target.closest('.tree__link');

    if (!button) {
        return;
    }

    toggle(button);
    markCurrent(button);
    showDesk(`/admin/desk/${button.dataset.category}`);
});

function select(category) {
    find.value = '';
    openTree(category);
    showDesk(`/admin/desk/${category}`);
    desk.focus({ preventScroll: true });
}

desk.addEventListener('click', (event) => {
    const link = event.target.closest('a[href^="/admin?category="]');
    const isNewTab = event.metaKey || event.ctrlKey || event.shiftKey;

    if (!link || isNewTab) {
        return;
    }

    event.preventDefault();
    select(new URL(link.href).searchParams.get('category'));
});

desk.addEventListener('click', (event) => {
    const step = event.target.closest('[data-page]');

    if (step) {
        showDesk(`/admin/desk/${headline().dataset.category}?page=${step.dataset.page}`);
    }
});

desk.addEventListener('click', (event) => {
    const tab = event.target.closest('[role="tab"]');

    if (tab) {
        chooseTab(tab);
    }
});

desk.addEventListener('change', ({ target }) => {
    if (target === pageBox()) {
        selectPage(target.checked);
        return;
    }

    if (target.matches('.tick__box')) {
        showSelection();
    }
});

desk.addEventListener('click', (event) => {
    if (event.target.closest('[data-clear]')) {
        selectPage(false);
        pageBox().focus();
    }
});

desk.addEventListener('keydown', (event) => {
    const tab = event.target.closest('[role="tab"]');

    if (!tab) {
        return;
    }

    const tabs = [...desk.querySelectorAll('[role="tab"]')];
    const at = tabs.indexOf(tab);
    const moves = { ArrowLeft: at - 1, ArrowRight: at + 1, End: tabs.length - 1, Home: 0 };

    if (!(event.key in moves)) {
        return;
    }

    const next = tabs.at(moves[event.key] % tabs.length);

    event.preventDefault();
    next.focus();
    chooseTab(next);
});

find.addEventListener('input', showFound);

parentFind.addEventListener('input', () => {
    const query = encodeURIComponent(parentFind.value.trim());

    fillParents(`/admin/parents?q=${query}&moving=${moving}`, (html) => {
        parentChoices.innerHTML = html;
    });
});

settleDesk();
resumeRebuild();

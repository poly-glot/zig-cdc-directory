import { closest, field, markup, part, parts } from './dom.js';
import { tabAfter } from './rules.js';
import { latest, readHtml } from './server.js';
import { showNotice } from './toolbar.js';

const desk = part(document, '.desk');

const readDesk = latest(readHtml);

const headline = () => parts(desk, '.headline').at(0);
const tabs = () => parts(desk, '[role="tab"]');
const pageBox = () => field(desk, 'thead .tick__box');
const linkBoxes = () => parts(desk, 'tbody .tick__box').filter((box) => box instanceof HTMLInputElement);

let lastCategory = headline()?.dataset.category;

export const shownCategory = () => ({ ...headline()?.dataset });

export const latestCategory = () => lastCategory;

export const selectedLinks = () =>
    linkBoxes()
        .filter((box) => box.checked)
        .map((box) => box.closest('tr')?.dataset.link);

export const focusDesk = () => desk.focus({ preventScroll: true });

const headSize = new ResizeObserver(([entry]) => {
    desk.style.setProperty('--head-size', `${entry.borderBoxSize[0].blockSize}px`);
});

function showTab() {
    const chosen = location.hash === '#category' ? 'category' : 'links';

    for (const tab of tabs()) {
        const isChosen = tab.dataset.tab === chosen;

        tab.setAttribute('aria-selected', String(isChosen));
        tab.tabIndex = isChosen ? 0 : -1;
        part(desk, `#${tab.getAttribute('aria-controls')}`).hidden = !isChosen;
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
    part(desk, '.selection').hidden = count === 0;
    part(desk, '.selection__count').textContent = `${count} selected`;
    desk.querySelector('[data-action="approve"]')?.toggleAttribute('hidden', count > 0);
}

function selectPage(isSelected) {
    for (const box of linkBoxes()) {
        box.checked = isSelected;
    }

    showSelection();
}

function settle() {
    const head = desk.querySelector('.desk__head');

    showTab();
    headSize.disconnect();

    if (head) {
        headSize.observe(head);
    }
}

function fill(html, link) {
    desk.replaceChildren(markup(html));
    settle();
    desk.scrollTop = 0;
    lastCategory = headline()?.dataset.category ?? lastCategory;

    if (link) {
        desk.querySelector(`[data-link="${link.id}"]`)?.scrollIntoView({ block: 'nearest' });
    }
}

export async function showDesk(url, link) {
    const answer = await readDesk(url);

    if (!answer) {
        return true;
    }

    if (answer.failure) {
        showNotice(`The list could not be read. ${answer.failure}`);
        return false;
    }

    fill(answer.body, link);
    return true;
}

desk.addEventListener('click', (event) => {
    const step = closest(event, '[data-page]');
    const tab = closest(event, '[role="tab"]');

    if (step) {
        showNotice(null);
        showDesk(`/admin/desk/${shownCategory().category}?page=${step.dataset.page}`);
    }

    if (tab) {
        chooseTab(tab);
    }

    if (closest(event, '[data-clear]')) {
        selectPage(false);
        pageBox().focus();
    }
});

desk.addEventListener('change', ({ target }) => {
    const box = pageBox();

    if (target === box) {
        selectPage(box.checked);
        return;
    }

    showSelection();
});

desk.addEventListener('keydown', (event) => {
    const tab = closest(event, '[role="tab"]');

    if (!tab) {
        return;
    }

    const all = tabs();
    const at = tabAfter(event.key, all.indexOf(tab), all.length);

    if (at === null) {
        return;
    }

    const next = all[at];

    event.preventDefault();
    next.focus();
    chooseTab(next);
});

settle();

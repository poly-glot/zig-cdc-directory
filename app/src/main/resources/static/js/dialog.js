import { field, markup, part, parts } from './dom.js';
import { latest, readHtml } from './server.js';

function findDialog() {
    const dialog = document.querySelector('dialog');
    const form = dialog?.querySelector('form');

    if (!dialog || !form) {
        throw new TypeError('This page has no dialog');
    }

    return { dialog, form };
}

const { dialog, form } = findDialog();
const lookup = part(form, '[data-field="parent"]');
const change = part(form, '.dialog__change');
const search = field(lookup, '#parent-find');
const choices = part(lookup, '#parent-choices');
const unread = part(lookup, '.dialog__unread');

const readChoices = latest(readHtml);

let moving = '';

const isControl = (element) => element instanceof HTMLInputElement || element instanceof HTMLSelectElement;
const controls = (row) => parts(row, 'input, select').filter(isControl);

function show(row, isWanted) {
    row.hidden = !isWanted;

    for (const control of controls(row)) {
        control.disabled = !isWanted;
    }
}

function openLookup(isOpen) {
    show(lookup, isOpen);
    change.setAttribute('aria-expanded', String(isOpen));
    change.setAttribute('aria-label', isOpen ? 'Keep this category' : 'Change category');
    change.textContent = isOpen ? 'Keep' : 'Change';
}

function showFields(names, values) {
    const wanted = new Set(names);

    for (const row of parts(form, '[data-field]')) {
        show(row, wanted.has(row.dataset.field));

        for (const control of controls(row)) {
            if (values[control.name] !== undefined) {
                control.value = values[control.name];
            }
        }
    }
}

function showUnread(failure) {
    unread.textContent = failure ? `The categories could not be read. ${failure}` : '';
}

const PLAIN = {
    danger: false,
    lookup: { label: '', name: '' },
    moving: () => '',
    note: () => '',
    prefill: () => ({}),
};

export function ask(action, current) {
    const wanted = { ...PLAIN, ...action };
    const values = { path: '', ...wanted.prefill(current) };

    form.reset();
    part(form, '.dialog__title').textContent = wanted.title;
    part(form, '.dialog__note').textContent = wanted.note(current);
    part(form, '.dialog__confirm').textContent = wanted.confirm;
    part(form, '.dialog__confirm').classList.toggle('control--danger', wanted.danger);
    part(form, '.dialog__lookup').textContent = wanted.lookup.label;
    part(form, '.dialog__path').textContent = values.path;

    moving = wanted.moving(current);
    choices.setAttribute('name', wanted.lookup.name);
    choices.replaceChildren();
    showUnread(null);

    openLookup(false);
    showFields(wanted.fields, values);

    dialog.returnValue = '';
    dialog.showModal();

    return new Promise((resolve) => {
        dialog.addEventListener('close', () => resolve(dialog.returnValue === 'confirm'), { once: true });
    });
}

change.addEventListener('click', () => {
    const isOpen = change.getAttribute('aria-expanded') === 'true';

    openLookup(!isOpen);

    if (!isOpen) {
        search.focus();
    }
});

search.addEventListener('input', async () => {
    const query = encodeURIComponent(search.value.trim());
    const answer = await readChoices(`/admin/parents?q=${query}&moving=${moving}`);

    if (!answer) {
        return;
    }

    showUnread(answer.failure);

    if (!answer.failure) {
        choices.replaceChildren(markup(answer.body));
    }
});

export function readValues() {
    const entries = [...new FormData(form)].map(([key, value]) => [key, String(value).trim()]);

    return Object.fromEntries(entries);
}

const dialog = document.querySelector('.dialog');
const form = dialog.querySelector('form');
const lookup = form.querySelector('[data-field="parent"]');
const change = form.querySelector('.dialog__change');

function show(field, isWanted) {
    field.hidden = !isWanted;

    for (const control of field.querySelectorAll('input, select')) {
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

    for (const field of form.querySelectorAll('[data-field]')) {
        show(field, wanted.has(field.dataset.field));

        for (const control of field.querySelectorAll('input, select')) {
            if (values[control.name] !== undefined) {
                control.value = values[control.name];
            }
        }
    }
}

export function ask(action, current) {
    form.reset();
    form.querySelector('.dialog__title').textContent = action.title;
    form.querySelector('.dialog__note').textContent = action.note?.(current) ?? '';
    form.querySelector('.dialog__confirm').textContent = action.confirm;
    form.querySelector('.dialog__confirm').classList.toggle('control--danger', Boolean(action.danger));
    form.querySelector('.dialog__lookup').textContent = action.lookup?.label ?? '';
    lookup.querySelector('select').name = action.lookup?.name ?? '';

    const values = action.prefill?.(current) ?? {};

    form.querySelector('.dialog__path').textContent = values.path ?? '';
    openLookup(false);
    showFields(action.fields, values);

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
        lookup.querySelector('input').focus();
    }
});

export function readValues() {
    const entries = [...new FormData(form)].map(([key, value]) => [key, value.trim()]);

    return Object.fromEntries(entries);
}

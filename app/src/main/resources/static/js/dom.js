const missing = (selector) => new TypeError(`Nothing on this page matches ${selector}`);

export function part(root, selector) {
    const found = root.querySelector(selector);

    if (!(found instanceof HTMLElement)) {
        throw missing(selector);
    }

    return found;
}

export function field(root, selector) {
    const found = root.querySelector(selector);

    if (!(found instanceof HTMLInputElement)) {
        throw missing(selector);
    }

    return found;
}

export const parts = (root, selector) => [...root.querySelectorAll(selector)].filter((found) => found instanceof HTMLElement);

export function closest({ target }, selector) {
    const found = target instanceof Element ? target.closest(selector) : null;

    return found instanceof HTMLElement ? found : null;
}

export function markup(html) {
    const template = document.createElement('template');
    template.innerHTML = html;

    return template.content;
}

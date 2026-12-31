import { parts } from './dom.js';

const lists = parts(document, '.category__examples');

function fit(list) {
    const items = parts(list, ':scope > *');

    for (const item of items) {
        item.hidden = false;
    }

    const firstLine = items[0]?.offsetTop;

    for (const item of items) {
        item.hidden = item.offsetTop > firstLine || item.offsetWidth > list.clientWidth;
    }
}

const observer = new ResizeObserver((entries) => entries.forEach(({ target }) => fit(target)));

lists.forEach((list) => observer.observe(list));

document.fonts.ready.then(() => lists.forEach(fit));
